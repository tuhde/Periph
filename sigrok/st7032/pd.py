import sigrokdecode as srd

DEFAULT_ADDR = 0x3E

# Execution times (datasheet, 380 kHz oscillator), seconds
EXEC_S = 26.3e-6
CLEAR_S = 1.08e-3

(ANN_INSTR, ANN_DATA, ANN_TEXT, ANN_TIMING, ANN_WARNING) = range(5)

# Visible DDRAM window per line (16-column module)
COLUMNS = 16

BIAS = ('1/5', '1/4')
FOLLOWER_RATIO = ('1', '1.25', '1.5', '1.8', '2', '2.5', '3', '3.75')


def decode_instruction(b, table):
    """Return (name, description) of an instruction byte in instruction table 0 or 1."""
    if b & 0x80:
        return 'DDRAM', 'Set DDRAM address 0x%02X' % (b & 0x7F)
    if table == 1 and 0x10 <= b < 0x20 or table == 1 and 0x40 <= b < 0x80:
        high = b & 0x70
        if high == 0x10:
            return 'Bias', 'Bias/OSC: bias %s, F=%d' % (BIAS[(b >> 3) & 1], b & 7)
        if high == 0x40:
            return 'IconAddr', 'Set ICON address 0x%02X' % (b & 0x0F)
        if high == 0x50:
            return 'Power', 'Power/ICON/Contrast: icon %s, booster %s, C5C4=%d' % (
                'on' if b & 8 else 'off', 'on' if b & 4 else 'off', b & 3)
        if high == 0x60:
            return 'Follower', 'Follower: %s, ratio %s' % ('on' if b & 8 else 'off', FOLLOWER_RATIO[b & 7])
        return 'Contrast', 'Contrast low C3..C0 = %d' % (b & 0x0F)
    if b & 0x40:
        return 'CGRAM', 'Set CGRAM address 0x%02X' % (b & 0x3F)
    if b & 0x20:
        return 'Function', 'Function set: DL=%d, N=%d (%d line), DH=%d, IS=%d' % (
            (b >> 4) & 1, (b >> 3) & 1, 2 if b & 8 else 1, (b >> 2) & 1, b & 1)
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
    id = 'st7032'
    name = 'ST7032'
    longname = 'ST7032 character LCD controller'
    desc = 'Sitronix ST7032 character LCD controller on I2C (address 0x3E).'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['st7032']
    tags = ['IC', 'Display', 'LCD']

    options = (
        {'id': 'address', 'desc': 'I2C address', 'default': DEFAULT_ADDR},
    )

    annotations = (
        ('instruction', 'Instruction'),
        ('data', 'Data byte'),
        ('text', 'Text'),
        ('timing', 'Timing'),
        ('warning', 'Warning'),
    )
    annotation_rows = (
        ('data', 'Data', (ANN_INSTR, ANN_DATA)),
        ('text', 'Text', (ANN_TEXT,)),
        ('timing', 'Timing', (ANN_TIMING,)),
        ('warnings', 'Warnings', (ANN_WARNING,)),
    )

    def __init__(self):
        self.reset()

    def reset(self):
        self.samplerate = None
        self.state = 'IDLE'
        self.bytes = []             # (value, ss, es) of the current write transaction
        self.table = 0              # instruction table selected by Function Set IS
        self.clear_pending = False
        self.ready_at = None        # sample before which the controller is still busy
        self.target = 'DDRAM'       # DDRAM, CGRAM or ICON
        self.address = 0
        self.increment = True
        self.two_lines = True
        self.double_height = False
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

    def _busy_for(self, es, seconds):
        if self.samplerate:
            self.ready_at = es + self._samples(seconds)

    def _check_busy(self, ss, es):
        if self.ready_at is not None and ss < self.ready_at:
            self._warn(ss, es, 'Byte sent before the previous instruction has executed', 'BUSY')
        self.ready_at = None

    def _flush_text(self):
        if self.text:
            a = self.text_address
            line = 1 if self.two_lines and not self.double_height and a >= 0x40 else 0
            where = 'line %d col %d' % (line, a - 0x40 * line)
            self._put(self.text_span[0], self.text_span[1], ANN_TEXT,
                      ['%s: "%s"' % (where, self.text), self.text])
        self.text = ''
        self.text_span = None

    def _step(self, forward):
        a = self.address + (1 if forward else -1)
        if self.two_lines and not self.double_height:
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
        self._check_busy(ss, es)
        self._flush_text()
        name, desc = decode_instruction(value, self.table)
        self._put(ss, es, ANN_INSTR, ['%s (0x%02X)' % (desc, value), '%s %02X' % (name, value), name],
                  ('INSTRUCTION', (value, name)))
        if name == 'DDRAM':
            self.target, self.address = 'DDRAM', value & 0x7F
        elif name == 'CGRAM':
            self.target, self.address = 'CGRAM', value & 0x3F
        elif name == 'IconAddr':
            self.target, self.address = 'ICON', value & 0x0F
        elif name in ('Clear', 'Home'):
            self.target, self.address = 'DDRAM', 0
            if name == 'Clear':
                self.increment = True
            self._put(es, es, ANN_TIMING, ['clear_execution_start', 'CLR0'])
            self.clear_pending = True
        elif name == 'Entry':
            self.increment = bool(value & 2)
        elif name == 'Function':
            self.table = value & 1
            self.two_lines = bool(value & 8)
            self.double_height = bool(value & 4)
            if value & 2:
                self._warn(ss, es, 'Function set with bit 1 set (reserved)', 'FS?')
        elif name == 'Shift' and not value & 8:
            self._step(bool(value & 4))
        self._busy_for(es, CLEAR_S if name in ('Clear', 'Home') else EXEC_S)

    def _data(self, value, ss, es):
        self._check_busy(ss, es)
        py = ('DATA', (self.target, self.address, value))
        if self.target == 'CGRAM':
            pixels = ''.join('#' if value & (0x10 >> i) else '.' for i in range(5))
            self._put(ss, es, ANN_DATA, ['CGRAM 0x%02X: %s' % (self.address, pixels), pixels], py)
            self.address = (self.address + (1 if self.increment else -1)) & 0x3F
        elif self.target == 'ICON':
            self._put(ss, es, ANN_DATA, ['ICON 0x%02X: 0x%02X' % (self.address, value), 'I'], py)
            self.address = (self.address + 1) & 0x0F
        else:
            char = chr(value) if 0x20 <= value < 0x7E else '\\x%02X' % value
            self._put(ss, es, ANN_DATA, ["DDRAM 0x%02X: 0x%02X '%s'" % (self.address, value, char),
                                         char, 'D'], py)
            visible = (self.address & 0x3F) < COLUMNS and \
                (self.address < 0x40 or (self.two_lines and not self.double_height and self.address < 0x50))
            if not visible:
                self._warn(ss, es, 'DDRAM write outside the visible window (0x%02X)' % self.address, 'WIN?')
            if not self.text:
                self.text_address = self.address
                self.text_span = [ss, es]
            self.text += char
            self.text_span[1] = es
            self._step(self.increment)
        self._busy_for(es, EXEC_S)

    def _transaction(self):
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
            for value, vs, ve in self.bytes[i:i + count]:
                if control & 0x40:
                    self._data(value, vs, ve)
                else:
                    self._instruction(value, vs, ve)
            i += count
        self._flush_text()

    def _finish(self):
        if self.state == 'WRITE' and self.bytes:
            self._transaction()
        self.state = 'IDLE'
        self.bytes = []

    def decode(self, ss, es, data):
        ptype, pdata = data
        if ptype in ('START', 'START REPEAT'):
            self._finish()
            self.pending_start = (ss, es)
        elif ptype in ('ADDRESS WRITE', 'ADDRESS READ'):
            if pdata == self.options['address']:
                if self.clear_pending:
                    ss0, es0 = getattr(self, 'pending_start', (ss, es))
                    self._put(ss0, es0, ANN_TIMING, ['clear_execution_done', 'CLR1'])
                    self.clear_pending = False
                if ptype == 'ADDRESS READ':
                    self._warn(ss, es, 'Read transaction: the display is driven write-only', 'RD?')
                else:
                    self.state = 'WRITE'
        elif ptype == 'DATA WRITE' and self.state == 'WRITE':
            self.bytes.append((pdata, ss, es))
        elif ptype == 'STOP':
            self._finish()
