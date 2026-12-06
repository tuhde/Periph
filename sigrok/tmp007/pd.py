import sigrokdecode as srd

ADDRS = tuple(range(0x40, 0x48))

REGISTERS = {
    0x00: 'SENSOR_VOLTAGE', 0x01: 'TDIE', 0x02: 'CONFIG', 0x03: 'TOBJ', 0x04: 'STATUS',
    0x05: 'STATUS_MASK', 0x06: 'TOBJ_HIGH_LIMIT', 0x07: 'TOBJ_LOW_LIMIT',
    0x08: 'TDIE_HIGH_LIMIT', 0x09: 'TDIE_LOW_LIMIT', 0x0A: 'S0', 0x0B: 'A1', 0x0C: 'A2',
    0x0D: 'B0', 0x0E: 'B1', 0x0F: 'B2', 0x10: 'C2', 0x11: 'TC0', 0x12: 'TC1',
    0x1F: 'DEVICE_ID', 0x2A: 'MEMORY_ACCESS',
}

REG_CONFIG = 0x02
REG_STATUS = 0x04
REG_STATUS_MASK = 0x05
REG_DEVICE_ID = 0x1F
REG_MEMORY_ACCESS = 0x2A
LIMIT_REGS = (0x06, 0x07, 0x08, 0x09)
COEFF_REGS = tuple(range(0x0A, 0x13))

CONVERSION = ('1 avg 0.26 s', '2 avg 0.51 s', '4 avg 1.01 s', '8 avg 2.01 s', '16 avg 4.01 s',
              '1 avg per 1 s', '2 avg per 4 s', '4 avg per 4 s')
STATUS_FLAGS = ((15, 'ALRTF'), (14, 'CRTF'), (13, 'OHF'), (12, 'OLF'), (11, 'LHF'),
                (10, 'LLF'), (9, 'nDVF'), (8, 'MCRPT'), (7, 'DOF'))
MASK_FLAGS = ((15, 'ALRTEN'), (14, 'CRTEN'), (13, 'OHEN'), (12, 'OLEN'), (11, 'LHEN'),
              (10, 'LLEN'), (9, 'DVEN'), (8, 'MEM_C_EN'))

ANN_DATA = 0
ANN_STATUS = 1
ANN_WARNING = 2


def _signed(value, bits):
    sign = 1 << (bits - 1)
    return (value ^ sign) - sign


def _temp(word):
    """TOBJ/TDIE: 14 bit in bits 15:2 (arithmetic shift), 0.03125 degC/LSB."""
    return (_signed(word, 16) >> 2) * 0.03125


def _volts(word):
    return _signed(word, 16) * 156.25e-9


def _limit(word):
    """Limit registers: 10 bit in bits 15:6, 0.5 degC/LSB."""
    return (_signed(word, 16) >> 6) * 0.5


def _flags(word, table):
    set_flags = [name for bit, name in table if word & (1 << bit)]
    return ' '.join(set_flags) if set_flags else '-'


def _fields(reg, w):
    """Decode a 16-bit register into its fields (None if not decoded)."""
    if reg == REG_CONFIG:
        return ('RST=%d MOD=%s CR=%d (%s) ALRTEN=%d ALRTF=%d TC=%d MODE=%s'
                % ((w >> 15) & 1, 'on' if w & 0x1000 else 'power-down', (w >> 9) & 7,
                   CONVERSION[(w >> 9) & 7], (w >> 8) & 1, (w >> 7) & 1, (w >> 6) & 1,
                   'comparator' if w & 0x20 else 'interrupt'))
    if reg == REG_STATUS:
        return _flags(w, STATUS_FLAGS)
    if reg == REG_STATUS_MASK:
        return _flags(w, MASK_FLAGS)
    return None


def _with_short(strings):
    """Data/status annotations carry >= 3 tiers (long, medium, short); if a
    call site supplied fewer, derive the missing tier from the existing text
    (leading name token, <= 8 chars when it becomes the shortest tier) so a
    narrow PulseView zoom still has something to show."""
    strings = list(strings)
    if len(strings) >= 3 or not strings:
        return strings

    def lead(text):
        text = text.strip()
        n = 0
        while n < len(text) and (text[n].isalnum() or text[n] in '_→'):
            n += 1
        return text[:n]

    first = strings[0]
    words = first.split()
    for cand in (lead(strings[-1])[:8], lead(first), ' '.join(words[:2]).rstrip(':,'),
                 ' '.join(words[:3]).rstrip(':,'), lead(first)[:8]):
        if len(strings) >= 3:
            break
        if cand and cand not in strings and len(cand) < len(first):
            i = 0
            while i < len(strings) and len(strings[i]) > len(cand):
                i += 1
            strings.insert(i, cand)
    return strings


class Decoder(srd.Decoder):
    api_version = 3
    id = 'tmp007'
    name = 'TMP007'
    longname = 'TMP007 infrared temperature sensor'
    desc = 'Decode TMP007 I2C register read/write transactions.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['tmp007']
    tags = ['IC', 'Sensor']

    annotations = (
        ('data',    'Register value'),
        ('status',  'Configuration and status'),
        ('warning', 'Warning'),
    )
    annotation_rows = (
        ('data',     'Data',     (ANN_DATA,)),
        ('status',   'Status',   (ANN_STATUS,)),
        ('warnings', 'Warnings', (ANN_WARNING,)),
    )

    def put(self, ss, es, out, data):
        if out == self.out_ann:
            tiered = self.__dict__.get('_tiered')
            if tiered is None:
                tiered = self._tiered = {
                    c for rid, _title, classes in self.annotation_rows
                    if rid != 'warnings' for c in classes}
            if data[0] in tiered:
                data = [data[0], _with_short(data[1])]
                self._mirror_python(ss, es)
        super().put(ss, es, out, data)

    def _mirror_python(self, ss, es):
        """OUTPUT_PYTHON mirror of each transaction-level data annotation:
        ('REG_READ' | 'REG_WRITE', (register, bytes))."""
        out_py = self.__dict__.get('out_python')
        if out_py is None or self.__dict__.get('_py_span') == (ss, es):
            return
        self._py_span = (ss, es)
        buf = self.__dict__.get('databuf')
        if buf is None:
            return
        rw = 'READ' if self.__dict__.get('is_read') else 'WRITE'
        super().put(ss, es, out_py, ('REG_' + rw, (self.reg_ptr, bytes(b & 0xFF for b in buf))))

    def __init__(self):
        self.reset()

    def reset(self):
        self.state = 'IDLE'         # IDLE | GET_PTR | WRITE | READ | IGNORE
        self.ptr = None             # register pointer, kept across transactions
        self.buf = []               # (ss, es, byte) of the current data phase
        self.direction = None
        self.databuf = None
        self.is_read = False
        self.reg_ptr = None

    def start(self):
        self.out_ann = self.register(srd.OUTPUT_ANN)
        self.out_python = self.register(srd.OUTPUT_PYTHON)

    def _warn(self, ss, es, msg, tag):
        self.put(ss, es, self.out_ann, [ANN_WARNING, [msg, tag]])

    def _flush(self):
        """Annotate the data phase collected since the pointer / read address."""
        buf, self.buf = self.buf, []
        if not buf or self.ptr is None:
            return
        rw = 'W' if self.direction == 'W' else 'R'
        start = self.ptr
        self.databuf = [b for _, _, b in buf]
        self.is_read = rw == 'R'
        self.reg_ptr = start
        ss, es = buf[0][0], buf[-1][1]
        name = REGISTERS.get(start, '0x%02X' % start)
        vals = self.databuf
        if len(vals) < 2:
            self.put(ss, es, self.out_ann,
                     [ANN_DATA, ['%s %s [0x%02X]' % (rw, name, vals[0]), '%s %s' % (rw, name), name[:6]]])
            self.put(ss, es, self.out_python, ('DATA', (rw, start, bytes(vals))))
            return
        word = (vals[0] << 8) | vals[1]
        text = '%s %s [0x%04X]' % (rw, name, word)
        short = '%s %s' % (rw, name[:6])

        if start in (0x01, 0x03):
            val = _temp(word)
            extra = ''
            if start == 0x03 and word & 1:
                extra = ' (nDV: invalid)'
                self._warn(ss, es, 'TOBJ nDV set: object temperature invalid', 'nDV')
            label = 'T_die' if start == 0x01 else 'T_obj'
            self.put(ss, es, self.out_ann,
                     [ANN_DATA, ['%s = %.4f °C%s' % (text, val, extra), '%s=%.3f °C' % (label, val), label]])
            self.put(ss, es, self.out_python, ('DATA', (rw, start, val)))
        elif start == 0x00:
            val = _volts(word)
            self.put(ss, es, self.out_ann,
                     [ANN_DATA, ['%s = %.3f µV' % (text, val * 1e6), 'V=%.2f µV' % (val * 1e6), 'Vsens']])
            self.put(ss, es, self.out_python, ('DATA', (rw, start, val)))
        elif start in LIMIT_REGS:
            val = _limit(word)
            self.put(ss, es, self.out_ann,
                     [ANN_STATUS, ['%s = %.1f °C' % (text, val), '%s %.1f °C' % (short, val), short]])
            self.put(ss, es, self.out_python, ('STATUS', (rw, start, val)))
        elif start == REG_DEVICE_ID:
            self.put(ss, es, self.out_ann,
                     [ANN_DATA, ['%s (expect 0x0078)' % text, '%s 0x%04X' % (short, word), 'ID']])
            self.put(ss, es, self.out_python, ('DATA', (rw, start, word)))
            if rw == 'R' and word != 0x0078:
                self._warn(ss, es, 'DEVICE_ID 0x%04X: expected 0x0078' % word, 'ID?')
        elif start == REG_MEMORY_ACCESS:
            self.put(ss, es, self.out_ann, [ANN_STATUS, [text, '%s 0x%04X' % (short, word), short]])
            self.put(ss, es, self.out_python, ('STATUS', (rw, start, word)))
            if rw == 'W' and (word >> 8) == 0x6A and word & 0x0002:
                self._warn(ss, es, 'MEMORY_ACCESS store bit set: nonvolatile write', 'NVM!')
        elif start in COEFF_REGS:
            self.put(ss, es, self.out_ann, [ANN_STATUS, [text, '%s 0x%04X' % (short, word), short]])
            self.put(ss, es, self.out_python, ('STATUS', (rw, start, word)))
        else:
            fields = _fields(start, word)
            if fields is not None:
                self.put(ss, es, self.out_ann,
                         [ANN_STATUS, ['%s %s' % (text, fields), '%s 0x%04X' % (short, word), short]])
                self.put(ss, es, self.out_python, ('STATUS', (rw, start, word)))
            else:
                self.put(ss, es, self.out_ann, [ANN_DATA, [text, '%s 0x%04X' % (short, word), short]])
                self.put(ss, es, self.out_python, ('DATA', (rw, start, bytes(vals))))
        if rw == 'W' and start in (0x00, 0x01, 0x03, REG_STATUS, REG_DEVICE_ID):
            self._warn(ss, es, 'Write to read-only register %s' % name, 'RO')

    def decode(self, ss, es, data):
        ptype, pdata = data

        if ptype == 'START':
            self.state = 'IDLE'
            self.buf = []

        elif ptype == 'START REPEAT':
            # Pointer write, repeated START, read: one register access.
            self._flush()
            self.state = 'IDLE'

        elif ptype == 'ADDRESS WRITE':
            if pdata in ADDRS:
                self.state = 'GET_PTR'
                self.direction = 'W'
            else:
                self.state = 'IGNORE'

        elif ptype == 'ADDRESS READ':
            if pdata in ADDRS:
                self.state = 'READ'
                self.direction = 'R'
            else:
                self.state = 'IGNORE'

        elif ptype == 'DATA WRITE':
            if self.state == 'GET_PTR':
                self.ptr = pdata
                self.state = 'WRITE'
                self.databuf = None
                name = REGISTERS.get(pdata)
                if name is None:
                    self._warn(ss, es, 'Pointer 0x%02X is not a documented register' % pdata, 'PTR?')
                    name = '0x%02X' % pdata
                self.put(ss, es, self.out_ann,
                         [ANN_DATA, ['Pointer -> %s (0x%02X)' % (name, pdata),
                                     'PTR %s' % name, 'P%02X' % pdata]])
            elif self.state == 'WRITE':
                self.buf.append((ss, es, pdata))

        elif ptype == 'DATA READ':
            if self.state == 'READ':
                self.buf.append((ss, es, pdata))

        elif ptype == 'STOP':
            self._flush()
            self.state = 'IDLE'
