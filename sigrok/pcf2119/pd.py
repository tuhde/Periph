import sigrokdecode as srd

ADDRS = {0x3A, 0x3B}

CLEAR_MIN_S = 0.0011   # Clear display / Return home execution time (165 cycles at 150 kHz)

ANN_CONTROL = 0
ANN_INSTR   = 1
ANN_DATA    = 2
ANN_READ    = 3
ANN_WARNING = 4

CHARSETS_OFFSET = 'EFRS'   # ROMs with ASCII at 0xA0..0xFE instead of 0x20..0x7E
TC_LEVEL = {0: 0, 2: 1, 1: 2, 3: 3}   # TC register code -> temperature level (-0.16 .. -0.24 %/K)
VLCD_MAX_CODE = 58


def _warn_tag(msg):
    """Short tag for a warning message, used as the narrow-zoom tier."""
    m = msg.lower()
    if 'address' in m:
        return 'ADDR?'
    if any(k in m for k in ('busy', 'early', 'within')):
        return 'BUSY'
    if any(k in m for k in ('reserved', 'must be zero', 'low bits')):
        return 'BAD?'
    if any(k in m for k in ('without', 'missing', 'no byte')):
        return 'LEN?'
    return 'WARN'


def layout_name(m, sl):
    """Name of the layout selected by Function set bits M and SL."""
    if not m:
        return '1 line'
    return '1 line, MUX 1:9' if sl else '2 lines'


def position(addr, m, sl):
    """Row and column of a DDRAM address for the layout, as text."""
    if not m:
        return 'col %d' % addr if addr < 0x50 else 'addr 0x%02X' % addr
    if sl:
        return 'col %d' % (addr & 0x3F)
    return 'row %d col %d' % (1 if addr >= 0x40 else 0, addr & 0x3F)


def decode_instruction(b, h):
    """Return (name, text, bad_bits_warning or None) for an instruction byte in table H = h."""
    if b & 0xF0 == 0x30:   # Function set is the same in both tables
        m, sl, hh = (b >> 2) & 1, (b >> 1) & 1, b & 1
        return 'Function', 'Function set: %s, M=%d SL=%d, H=%d (%s table)' % (
            layout_name(m, sl), m, sl, hh, 'extended' if hh else 'standard'), None
    if h:
        if b == 0x00:
            return 'NOP', 'NOP', None
        if b & 0xFE == 0x02:
            return 'Screen', 'Screen configuration: L=%d (%s)' % (b & 1, 'mirrored' if b & 1 else 'standard'), None
        if b & 0xFC == 0x04:
            return 'Orient', 'Display configuration: P=%d (columns %s), Q=%d (rows %s)' % (
                (b >> 1) & 1, 'mirrored' if b & 2 else 'normal', b & 1, 'mirrored' if b & 1 else 'normal'), None
        if b & 0xF8 == 0x08:
            return 'Icon', 'Icon control: icons-only %s, icon blink %s, direct mode %s' % (
                'on' if b & 4 else 'off', 'on' if b & 2 else 'off', 'on' if b & 1 else 'off'), None
        if b & 0xFC == 0x10:
            code = b & 3
            return 'TempCoef', 'Temperature coefficient: TC=%d (level %d)' % (code, TC_LEVEL[code]), None
        if b & 0xFC == 0x40:
            s = b & 3
            if s == 3:
                return 'HV', 'HV generator stages: S=3', 'HV stages code S=3 is forbidden'
            return 'HV', 'HV generator stages: x%d' % (s + 2), None
        if b & 0xC0 == 0x80:
            code = b & 0x3F
            bad = 'VLCD code %d above 58 (exceeds 6.5 V)' % code if code > VLCD_MAX_CODE else None
            volts = 'generator off' if code == 0 else '%.2f V' % (1.82 + 0.08 * code)
            return 'VA', 'VLCD VA: code %d (%s)' % (code, volts), bad
        if b & 0xC0 == 0xC0:
            code = b & 0x3F
            bad = 'VLCD code %d above 58 (exceeds 6.5 V)' % code if code > VLCD_MAX_CODE else None
            volts = 'generator off' if code == 0 else '%.2f V' % (1.82 + 0.08 * code)
            return 'VB', 'Icon-mode VLCD VB: code %d (%s)' % (code, volts), bad
        return 'Reserved', 'Reserved extended instruction 0x%02X' % b, 'Extended instruction 0x%02X is reserved' % b
    if b == 0x00:
        return 'NOP', 'NOP', None
    if b == 0x01:
        return 'Clear', 'Clear display', None
    if b & 0xFE == 0x02:
        return 'Home', 'Return home', None
    if b & 0xFC == 0x04:
        return 'Entry', 'Entry mode: %s, shift %s' % (
            'increment' if b & 2 else 'decrement', 'on' if b & 1 else 'off'), None
    if b & 0xF8 == 0x08:
        return 'Display', 'Display control: display %s, cursor %s, blink %s' % (
            'on' if b & 4 else 'off', 'on' if b & 2 else 'off', 'on' if b & 1 else 'off'), None
    if b & 0xF0 == 0x10:
        bad = 'Shift instruction 0x%02X has non-zero bits 1:0 (must be zero)' % b if b & 3 else None
        return 'Shift', 'Shift %s %s' % ('display' if b & 8 else 'cursor', 'right' if b & 4 else 'left'), bad
    if b & 0xC0 == 0x40:
        return 'CGRAM', 'Set CGRAM address 0x%02X (char %d row %d)' % (b & 0x3F, (b & 0x3F) >> 3, b & 7), None
    if b & 0x80:
        return 'DDRAM', 'Set DDRAM address 0x%02X' % (b & 0x7F), None
    return 'Reserved', 'Reserved instruction 0x%02X' % b, 'Instruction 0x%02X is reserved' % b


class Decoder(srd.Decoder):
    api_version = 3
    id = 'pcf2119'
    name = 'PCF2119'
    longname = 'PCF2119 / PCF2113 character LCD controller/driver with icons'
    desc = 'Decode PCF2119 / PCF2113 I2C control bytes, instructions and display data.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['pcf2119']
    tags = ['IC', 'Display', 'LCD']

    options = (
        {'id': 'charset', 'desc': 'Character ROM of the type number', 'default': 'A',
         'values': ('A', 'D', 'E', 'F', 'I', 'R', 'S', 'W')},
    )

    annotations = (
        ('control',     'Control byte'),
        ('instruction', 'Instruction'),
        ('data',        'Display data written'),
        ('read',        'Read-back'),
        ('warning',     'Warning'),
    )
    annotation_rows = (
        ('data',     'Data',     (ANN_CONTROL, ANN_INSTR, ANN_DATA, ANN_READ)),
        ('warnings', 'Warnings', (ANN_WARNING,)),
    )

    def __init__(self):
        self.reset()

    def reset(self):
        self.samplerate = None
        self.state = 'IDLE'
        self.addr = None
        self.is_read = False
        self.ss_block = None
        self.es = None
        self.bytes = []          # (value, ss, es)
        self.h = 0               # instruction table: 0 standard, 1 extended
        self.m = 0               # function set M / SL (power-on: 1 line)
        self.sl = 0
        self.target = 'DDRAM'    # where data bytes go
        self.address = 0         # tracked address counter
        self.increment = True
        self.read_rs = 0         # RS of the last control byte written (selects what a read returns)
        self.busy_until = None   # sample number until which the chip is busy after Clear / Home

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

    def _warn(self, ss, es, msg):
        self._put(ss, es, ANN_WARNING, [msg, _warn_tag(msg)])

    # -- transaction parsing ---------------------------------------------------------

    def _step_address(self):
        self.address = (self.address + (1 if self.increment else -1)) & 0x7F

    def _instruction(self, value, ss, es, busy):
        name, text, bad = decode_instruction(value, self.h)
        if bad:
            self._warn(ss, es, bad)
        if busy:
            self._warn(ss, es, 'Instruction 0x%02X follows Clear / Return home within 1.1 ms: the chip is busy and ignores it' % value)
        if name == 'Clear':
            self.address = 0
            self.increment = True
            self.target = 'DDRAM'
        elif name == 'Home':
            self.address = 0
            self.target = 'DDRAM'
        elif name == 'Entry':
            self.increment = bool(value & 2)
        elif name == 'Function':
            self.m, self.sl, self.h = (value >> 2) & 1, (value >> 1) & 1, value & 1
        elif name == 'DDRAM':
            self.target = 'DDRAM'
            self.address = value & 0x7F
            text += ' (%s)' % position(self.address, self.m, self.sl)
        elif name == 'CGRAM':
            self.target = 'CGRAM'
            self.address = (self.address & 0x40) | (value & 0x3F)
        self._put(ss, es, ANN_INSTR, [text, '%s 0x%02X' % (name, value), name],
                  ('INSTRUCTION', (value, name)))
        return name in ('Clear', 'Home')

    def _data_run(self, run):
        ss, es = run[0][1], run[-1][2]
        vals = [v for v, _s, _e in run]
        if self.target == 'DDRAM':
            where = position(self.address, self.m, self.sl)
            off = 0x80 if self.options['charset'] in CHARSETS_OFFSET else 0
            text = ''.join(chr(v - off) if 0x20 <= v - off < 0x7F else '·' for v in vals)
            long = 'Write DDRAM %s: "%s" [%s]' % (where, text, ' '.join('%02X' % v for v in vals))
            medium = 'DDRAM "%s"' % text
        else:
            pats = ' '.join(''.join('X' if (v >> (4 - k)) & 1 else '.' for k in range(5)) for v in vals)
            long = 'Write CGRAM 0x%02X: %s' % (self.address, pats)
            medium = 'CGRAM %d bytes' % len(vals)
        for _ in vals:
            self._step_address()
        self._put(ss, es, ANN_DATA, [long, medium, 'D[%d]' % len(vals)], ('DATA', (self.target, bytes(vals))))

    def _finish_write(self):
        items = self.bytes
        if not items:
            return
        i = 0
        busy = False
        while i < len(items):
            value, ss, es = items[i]
            co, rs, rw = (value >> 7) & 1, (value >> 6) & 1, (value >> 5) & 1
            if value & 0x1F:
                self._warn(ss, es, 'Control byte 0x%02X has non-zero low bits (must be zero)' % value)
            self._put(ss, es, ANN_CONTROL, [
                'Control 0x%02X: Co=%d %s%s' % (value, co, 'data' if rs else 'instruction', ' read' if rw else ''),
                'Ctrl %02X' % value, 'C'], None)
            self.read_rs = rs
            i += 1
            if i >= len(items):
                if not rw:  # a lone read control byte is the write phase of a read-back
                    self._warn(ss, es, 'Control byte 0x%02X without a following byte' % value)
                break
            count = 1 if co else len(items) - i
            payload = items[i:i + count]
            i += count
            if rw:
                self._warn(ss, es, 'Control byte 0x%02X selects a read inside a write transaction' % value)
                continue
            if rs:
                self._data_run(payload)
            else:
                for v, s, e in payload:
                    busy = self._instruction(v, s, e, busy)
        if items:
            last_end = items[-1][2]
            if self.samplerate and decode_instruction(items[-1][0], self.h)[0] in ('Clear', 'Home') and not self.read_rs:
                self.busy_until = last_end + int(CLEAR_MIN_S * self.samplerate)
            else:
                self.busy_until = None

    def _finish_read(self):
        vals = [v for v, _s, _e in self.bytes]
        if not vals:
            return
        ss, es = self.bytes[0][1], self.bytes[-1][2]
        if self.read_rs:
            self._put(ss, es, ANN_READ, ['Read data: %s' % ' '.join('%02X' % v for v in vals),
                                         'R[%d]' % len(vals)], ('READ', ('data', bytes(vals))))
            return
        v = vals[0]
        self._put(ss, es, ANN_READ, ['Read: busy=%d, address=0x%02X' % ((v >> 7) & 1, v & 0x7F),
                                     'BF=%d AC=%02X' % ((v >> 7) & 1, v & 0x7F), 'R'],
                  ('READ', ('busy', bytes(vals))))

    def _finish_transaction(self):
        if self.state not in ('GET_WRITE', 'GET_READ'):
            return
        if self.state == 'GET_WRITE':
            self._finish_write()
        else:
            self._finish_read()
        self.state = 'IDLE'
        self.bytes = []

    def decode(self, ss, es, data):
        ptype, pdata = data
        self.es = es

        if ptype in ('START', 'START REPEAT'):
            self._finish_transaction()
            self.ss_block = ss
            self.bytes = []
            self.state = 'GET_ADDR'
            if self.busy_until is not None and ss < self.busy_until:
                self._warn(ss, es, 'Transaction starts within 1.1 ms of Clear / Return home: the chip may still be busy')
            self.busy_until = None

        elif ptype in ('ADDRESS READ', 'ADDRESS WRITE'):
            if pdata not in ADDRS:
                self._warn(ss, es, 'Unexpected address 0x%02X' % pdata)
                self.state = 'IDLE'
                return
            self.addr = pdata
            self.is_read = ptype == 'ADDRESS READ'
            self.state = 'GET_READ' if self.is_read else 'GET_WRITE'

        elif ptype == 'DATA WRITE' and self.state == 'GET_WRITE':
            self.bytes.append((pdata, ss, es))

        elif ptype == 'DATA READ' and self.state == 'GET_READ':
            self.bytes.append((pdata, ss, es))

        elif ptype == 'STOP':
            self._finish_transaction()
