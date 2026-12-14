import sigrokdecode as srd

PCF8574_ADDRS = set(range(0x20, 0x28)) | set(range(0x38, 0x40))
NATIVE_ADDRS = set(range(0x3C, 0x40))

# PCF8574 bits of the usual backpack wiring
BIT_RS, BIT_RW, BIT_E, BIT_BL = 0x01, 0x02, 0x04, 0x08

# Execution times of the datasheet (270 kHz), seconds
EXEC_S = 37e-6
CLEAR_S = 1.52e-3
RESET_FIRST_S = 4.1e-3
RESET_NEXT_S = 100e-6
# Hosts that send one expander byte per transaction: a lone 0x3 nibble followed by a
# pause this long is a reset strobe, not the first half of a byte.
LONE_GAP_S = 3e-3

(ANN_INSTR, ANN_DATA, ANN_TEXT, ANN_STATUS, ANN_TIMING, ANN_WARNING) = range(6)


def decode_instruction(b):
    """Return (name, description) of an instruction byte."""
    if b & 0x80:
        return 'DDRAM', 'Set DDRAM address 0x%02X' % (b & 0x7F)
    if b & 0x40:
        return 'CGRAM', 'Set CGRAM address 0x%02X' % (b & 0x3F)
    if b & 0x20:
        return 'Function', 'Function set: DL=%d (%d-bit), N=%d (%d line), F=%d (5x%d)' % (
            (b >> 4) & 1, 8 if b & 0x10 else 4, (b >> 3) & 1, 2 if b & 8 else 1,
            (b >> 2) & 1, 10 if b & 4 else 8)
    if b & 0x10:
        return 'Shift', 'Shift %s %s' % ('display' if b & 8 else 'cursor', 'right' if b & 4 else 'left')
    if b & 0x08:
        return 'Display', 'Display control: display %s, cursor %s, blink %s' % (
            'on' if b & 4 else 'off', 'on' if b & 2 else 'off', 'on' if b & 1 else 'off')
    if b & 0x04:
        return 'Entry', 'Entry mode: %s, shift %s' % (
            'increment' if b & 2 else 'decrement', 'on' if b & 1 else 'off')
    if b & 0x02:
        return 'Home', 'Return home'
    if b & 0x01:
        return 'Clear', 'Clear display'
    return 'NOP', 'No operation'


class Decoder(srd.Decoder):
    api_version = 3
    id = 'hd44780'
    name = 'HD44780'
    longname = 'HD44780 character LCD controller'
    desc = 'HD44780-compatible character LCD behind a PCF8574 backpack or on native I2C.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['hd44780']
    tags = ['IC', 'Display', 'LCD']

    options = (
        {'id': 'link', 'desc': 'Link to the controller', 'default': 'pcf8574',
         'values': ('pcf8574', 'native')},
        {'id': 'address', 'desc': 'I2C address (0 = any of the link)', 'default': 0},
    )

    annotations = (
        ('instruction', 'Instruction'),
        ('data', 'Data byte'),
        ('text', 'Text'),
        ('status', 'Status'),
        ('timing', 'Timing'),
        ('warning', 'Warning'),
    )
    annotation_rows = (
        ('data', 'Data', (ANN_INSTR, ANN_DATA)),
        ('text', 'Text', (ANN_TEXT,)),
        ('status', 'Status', (ANN_STATUS,)),
        ('timing', 'Timing', (ANN_TIMING,)),
        ('warnings', 'Warnings', (ANN_WARNING,)),
    )

    def __init__(self):
        self.reset()

    def reset(self):
        self.samplerate = None
        self.state = 'IDLE'
        self.bytes = []             # (value, ss, es) of the current write transaction
        self.port = None            # last PCF8574 output byte
        self.backlight = None
        self.eight_bit = False      # controller interface width as followed from the bus
        self.high = None            # pending high nibble: (nibble, rs, ss, es)
        self.reset_strobes = 0
        self.clear_pending = False
        self.ready_at = None        # sample before which the controller is still busy
        self.target = 'DDRAM'
        self.address = 0
        self.increment = True
        self.two_lines = True
        self.text = ''
        self.text_span = None
        self.text_address = 0

    def metadata(self, key, value):
        if key == srd.SRD_CONF_SAMPLERATE:
            self.samplerate = value

    def start(self):
        self.out_ann = self.register(srd.OUTPUT_ANN)
        self.out_python = self.register(srd.OUTPUT_PYTHON)

    def _put(self, ss, es, cls, texts, py=None):
        self.put(ss, es, self.out_ann, [cls, texts])
        if py is not None:
            self.put(ss, es, self.out_python, py)

    def _warn(self, ss, es, msg, short):
        self._put(ss, es, ANN_WARNING, [msg, short])

    def _samples(self, seconds):
        return int(seconds * self.samplerate) if self.samplerate else 0

    # -- controller model ------------------------------------------------------------

    def _enable_rises(self, ss, es):
        """The host starts the next transfer (E rising / next value byte)."""
        if self.clear_pending:
            self._put(ss, es, ANN_TIMING, ['clear_execution_done', 'CLR1'])
            self.clear_pending = False
        if self.ready_at is not None and es < self.ready_at:
            self._warn(ss, es, 'Transfer before the previous instruction has executed', 'BUSY')
        self.ready_at = None

    def _busy_for(self, es, seconds):
        if self.samplerate:
            self.ready_at = es + self._samples(seconds)

    def _flush_text(self):
        if self.text:
            a = self.text_address
            line = 1 if self.two_lines and a >= 0x40 else 0
            where = 'line %d col %d' % (line, a - 0x40 * line)
            self._put(self.text_span[0], self.text_span[1], ANN_TEXT,
                      ['%s: "%s"' % (where, self.text), self.text])
        self.text = ''
        self.text_span = None

    def _step(self, forward):
        a = self.address + (1 if forward else -1)
        if self.two_lines:
            if a == 0x28:
                a = 0x40
            elif a == 0x68 or a < 0:
                a = 0x00 if forward else 0x67
            elif a == 0x3F:
                a = 0x27
        else:
            a %= 0x50
        self.address = a

    def _instruction(self, value, ss, es):
        self._flush_text()
        name, desc = decode_instruction(value)
        self._put(ss, es, ANN_INSTR, ['%s (0x%02X)' % (desc, value), '%s %02X' % (name, value), name],
                  ('INSTRUCTION', (value, name)))
        if name == 'DDRAM':
            self.target, self.address = 'DDRAM', value & 0x7F
        elif name == 'CGRAM':
            self.target, self.address = 'CGRAM', value & 0x3F
        elif name in ('Clear', 'Home'):
            self.target, self.address = 'DDRAM', 0
            if name == 'Clear':
                self.increment = True
            self._put(ss, es, ANN_TIMING, ['clear_execution_start', 'CLR0'])
            self.clear_pending = True
        elif name == 'Entry':
            self.increment = bool(value & 2)
        elif name == 'Function':
            self.two_lines = bool(value & 8)
        elif name == 'Shift' and not value & 8:
            self._step(bool(value & 4))
        self._busy_for(es, CLEAR_S if name in ('Clear', 'Home') else EXEC_S)

    def _data(self, value, ss, es):
        py = ('DATA', (self.target, self.address, value))
        if self.target == 'CGRAM':
            pixels = ''.join('#' if value & (0x10 >> i) else '.' for i in range(5))
            self._put(ss, es, ANN_DATA, ['CGRAM 0x%02X: %s' % (self.address, pixels), pixels], py)
            self.address = (self.address + (1 if self.increment else -1)) & 0x3F
        else:
            char = chr(value) if 0x20 <= value < 0x7E and value != 0x5C else '\\x%02X' % value
            self._put(ss, es, ANN_DATA, ["DDRAM 0x%02X: 0x%02X '%s'" % (self.address, value, char),
                                         char, 'D'], py)
            if not self.text:
                self.text_address = self.address
                self.text_span = [ss, es]
            self.text += char
            self.text_span[1] = es
            self._step(self.increment)
        self._busy_for(es, EXEC_S)

    # -- PCF8574 link ----------------------------------------------------------------

    def _reset_strobe(self, nibble, ss, es):
        """One strobe while the controller is in 8-bit mode (D3..D0 are not wired)."""
        self._flush_text()
        self.high = None
        if nibble == 0x3:
            self.eight_bit = True
            self.reset_strobes += 1
            self._put(ss, es, ANN_INSTR, ['Function set 8-bit (reset strobe %d)' % self.reset_strobes,
                                          'Reset %d' % self.reset_strobes, 'R'],
                      ('INSTRUCTION', (0x30, 'Function')))
            if self.reset_strobes == 1:
                self._put(ss, es, ANN_TIMING, ['init_reset_start', 'RST0'])
            elif self.reset_strobes == 2:
                self._put(ss, es, ANN_TIMING, ['init_reset_done', 'RST1'])
            self._busy_for(es, RESET_FIRST_S if self.reset_strobes == 1 else RESET_NEXT_S)
        elif nibble == 0x2:
            self.eight_bit = False
            self.reset_strobes = 0
            self._put(ss, es, ANN_INSTR, ['Function set: switch to the 4-bit interface', '4-bit', '4'],
                      ('INSTRUCTION', (0x20, 'Function')))
            self._busy_for(es, EXEC_S)
        else:
            self._instruction(nibble << 4, ss, es)

    def _latch(self, nibble, rs, ss, es, strobe):
        """A nibble latched by a falling edge of E; `strobe` = a lone E pulse written as one
        multi-byte transaction, which only the initialisation sequence does."""
        if strobe and not rs:
            self._reset_strobe(nibble, ss, es)
            return
        if self.eight_bit:
            if not rs:
                self._reset_strobe(nibble, ss, es)
                return
            self.eight_bit = False
        if self.high is not None:
            first, first_rs, first_ss, first_es = self.high
            if first == 0x3 and not first_rs and self.samplerate and ss - first_es > self._samples(LONE_GAP_S):
                self.high = None
                self.reset_strobes = 0
                self._reset_strobe(first, first_ss, first_es)
                self._latch(nibble, rs, ss, es, strobe)
                return
            self.high = None
            value = (first << 4) | nibble
            if rs:
                self._data(value, first_ss, es)
            else:
                self.reset_strobes = 0
                self._instruction(value, first_ss, es)
        else:
            self.high = (nibble, rs, ss, es)

    def _expander(self):
        falls = sum(1 for i, (v, _s, _e) in enumerate(self.bytes)
                    if not v & BIT_E and (self.bytes[i - 1][0] if i else self.port or 0) & BIT_E)
        strobe = falls == 1 and len(self.bytes) > 1
        read_warned = False
        for value, ss, es in self.bytes:
            previous = self.port
            self.port = value
            if value & BIT_RW and not read_warned:
                self._warn(ss, es, 'R/W = 1: the backpack link is write-only', 'RW?')
                read_warned = True
            backlight = bool(value & BIT_BL)
            if backlight != self.backlight:
                self.backlight = backlight
                state = 'on' if backlight else 'off'
                self._put(ss, es, ANN_STATUS, ['Backlight %s' % state, 'BL %s' % state],
                          ('BACKLIGHT', backlight))
            was_high = previous is not None and previous & BIT_E
            if value & BIT_E and not was_high:
                self._enable_rises(ss, es)
            elif was_high and not value & BIT_E:
                self._latch(previous >> 4, previous & BIT_RS, ss, es, strobe)
        # Hosts that write one byte per transaction leave E high between two of them.
        if len(self.bytes) > 1 and self.bytes[-1][0] & BIT_E:
            _v, ss, es = self.bytes[-1]
            self._warn(ss, es, 'E left high at the end of the transaction', 'E?')

    # -- native I2C link -------------------------------------------------------------

    def _native(self):
        i = 0
        while i < len(self.bytes):
            control, ss, es = self.bytes[i]
            i += 1
            if control & 0x3F:
                self._warn(ss, es, 'Control byte 0x%02X has non-zero low bits' % control, 'CTRL?')
            if i >= len(self.bytes):
                self._warn(ss, es, 'Control byte without a following byte', 'LEN?')
                break
            count = 1 if control & 0x80 else len(self.bytes) - i
            for value, ss, es in self.bytes[i:i + count]:
                self._enable_rises(ss, es)
                if control & 0x40:
                    self._data(value, ss, es)
                else:
                    self._instruction(value, ss, es)
            i += count

    def _finish(self):
        if self.state == 'WRITE' and self.bytes:
            if self.options['link'] == 'native':
                self._native()
            else:
                self._expander()
        self.state = 'IDLE'
        self.bytes = []

    def decode(self, ss, es, data):
        ptype, pdata = data
        if ptype in ('START', 'START REPEAT'):
            self._finish()
        elif ptype in ('ADDRESS WRITE', 'ADDRESS READ'):
            allowed = NATIVE_ADDRS if self.options['link'] == 'native' else PCF8574_ADDRS
            wanted = self.options['address']
            if (pdata == wanted) if wanted else (pdata in allowed):
                if ptype == 'ADDRESS READ':
                    self._warn(ss, es, 'Read transaction: the display is driven write-only', 'RD?')
                else:
                    self.state = 'WRITE'
        elif ptype == 'DATA WRITE' and self.state == 'WRITE':
            self.bytes.append((pdata, ss, es))
        elif ptype == 'STOP':
            self._finish()
