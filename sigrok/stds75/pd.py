import sigrokdecode as srd

ADDRS = set(range(0x48, 0x50))

REG_TEMP = 0x00
REG_CONF = 0x01
REG_THYS = 0x02
REG_TOS = 0x03

REGISTERS = {
    REG_TEMP: 'TEMP',
    REG_CONF: 'CONF',
    REG_THYS: 'THYS',
    REG_TOS: 'TOS',
}

FAULTS = ('1', '2', '4', '6')
RESOLUTIONS = (9, 10, 11, 12)

ANN_DATA = 0
ANN_STATUS = 1
ANN_WARNING = 2


def _signed(value, bits):
    sign = 1 << (bits - 1)
    return (value ^ sign) - sign


def _temp(word):
    """TEMP: signed 16-bit word / 256 (LSB 0.5 … 0.0625 °C by resolution)."""
    return _signed(word, 16) / 256.0


def _limit(word):
    """TOS/THYS: 12 bits in bits 15:4, 0.0625 °C per LSB."""
    return _signed(word >> 4, 12) * 0.0625


def _conf(raw):
    return ('RC=%d-bit FT=%s POL=%s M=%s SD=%d'
            % (RESOLUTIONS[(raw >> 5) & 3], FAULTS[(raw >> 3) & 3],
               'active-high' if raw & 0x04 else 'active-low',
               'interrupt' if raw & 0x02 else 'comparator',
               raw & 1))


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
    id = 'stds75'
    name = 'STDS75'
    longname = 'STDS75 digital temperature sensor and thermal watchdog'
    desc = 'Decode STDS75 I2C register read/write transactions.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['stds75']
    tags = ['IC', 'Sensor']

    annotations = (
        ('data',    'Register value'),
        ('status',  'CONF'),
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
        self.ptr = None             # pointer register, kept across transactions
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
        ss, es = buf[0][0], buf[-1][1]
        reg = self.ptr & 0x03
        name = REGISTERS[reg]
        self.databuf = [b for _, _, b in buf]
        self.is_read = rw == 'R'
        self.reg_ptr = reg
        if rw == 'W' and reg == REG_TEMP:
            self._warn(ss, es, 'Write to read-only TEMP register', 'RO')
            return
        if reg == REG_CONF:
            value = buf[0][2]
            self.put(ss, buf[0][1], self.out_ann,
                     [ANN_STATUS, ['%s CONF [0x%02X] %s' % (rw, value, _conf(value)),
                                   '%s CONF 0x%02X' % (rw, value),
                                   '%s CF' % rw]])
            self.put(ss, buf[0][1], self.out_python, ('STATUS', (rw, reg, value)))
            if rw == 'W' and value & 0x80:
                self._warn(ss, buf[0][1], 'CONF write sets reserved bit 7 (0x%02X)' % value, 'RSVD')
            return
        if len(buf) < 2:
            value = _signed(buf[0][2], 8)   # MSB = whole degrees for TEMP, TOS and THYS
            self._warn(ss, es, '%s of 1 byte from %s: reduced 1 °C resolution' % (
                'Read' if rw == 'R' else 'Write', name), 'LEN?')
            self.put(ss, es, self.out_ann,
                     [ANN_DATA, ['%s %s [0x%02X] %d °C (MSB only)' % (rw, name, buf[0][2], value),
                                 '%s %s %d °C' % (rw, name, value),
                                 '%d°' % value]])
            self.put(ss, es, self.out_python, ('DATA', (rw, reg, float(value))))
            return
        word = (buf[0][2] << 8) | buf[1][2]
        es = buf[1][1]
        if reg == REG_TEMP:
            c = _temp(word)
            long_text = '%s %s [0x%04X] %.3f °C' % (rw, name, word, c)
        else:
            c = _limit(word)
            long_text = '%s %s [0x%04X] %.4f °C' % (rw, name, word, c)
        self.put(ss, es, self.out_ann,
                 [ANN_DATA, [long_text, '%s %s %.2f °C' % (rw, name, c), '%.2f°' % c]])
        self.put(ss, es, self.out_python, ('DATA', (rw, reg, c)))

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
                if pdata > 0x03:
                    self._warn(ss, es, 'Pointer 0x%02X above 0x03 (only 0x00-0x03 exist)' % pdata, 'PTR?')
                self.databuf = None
                self.put(ss, es, self.out_ann,
                         [ANN_DATA, ['Pointer → %s (0x%02X)' % (REGISTERS[pdata & 0x03], pdata),
                                     'PTR %s' % REGISTERS[pdata & 0x03],
                                     'P%02X' % pdata]])
            elif self.state == 'WRITE':
                self.buf.append((ss, es, pdata))

        elif ptype == 'DATA READ':
            if self.state == 'READ':
                self.buf.append((ss, es, pdata))

        elif ptype == 'STOP':
            self._flush()
            self.state = 'IDLE'
