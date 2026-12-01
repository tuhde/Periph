import sigrokdecode as srd

ADDRESSES = (0x68, 0x69, 0x6A, 0x6B)

CONTROLS = {
    0: 'execute address', 1: 'read flags', 2: 'reset prescaler', 3: 'time adjust',
    4: 'reset NODA', 5: 'set NODA', 6: 'reset COMP', 7: 'not used',
}

ADDRESS_NAMES = (
    'time hours', 'time minutes', 'time days', 'time months',
    'alarm hours', 'alarm minutes', 'alarm days', 'alarm months',
)

# (BCD mask, low, high, label) per address nibble & 3.
FIELDS = ((0x3F, 0, 23, 'hour'), (0x7F, 0, 59, 'minute'), (0x3F, 1, 31, 'day'), (0x1F, 1, 12, 'month'))

ANN_DATA = 0
ANN_VALUE = 1
ANN_STATUS = 2
ANN_WARNING = 3


def _with_short(strings):
    """Data annotations carry >= 3 tiers (long, medium, short); if a call site
    supplied fewer, derive the missing tier from the existing text so a narrow
    PulseView zoom still has something to show."""
    strings = list(strings)
    while 0 < len(strings) < 3:
        strings.append(strings[-1].split()[0][:8])
    return strings


def _bcd(b):
    return (b >> 4) * 10 + (b & 0x0F)


def _bcd_ok(v):
    return (v & 0x0F) <= 9 and (v >> 4) <= 9


def _next_address(a):
    # B1:B0 auto-increment; no carry into B2.
    return (a & 0x04) | ((a + 1) & 0x03)


def _flags_text(v):
    return 'NODA=%d COMP=%d POWF=%d SEC=%d MIN=%d' % (
        (v >> 2) & 1, (v >> 1) & 1, v & 1, (v >> 3) & 1, (v >> 4) & 1)


class Decoder(srd.Decoder):
    api_version = 3
    id = 'pcf8573'
    name = 'PCF8573'
    longname = 'NXP PCF8573 clock/calendar with power-fail detector (I2C)'
    desc = 'Decode PCF8573 I2C transactions: mode pointer, BCD time and alarm counters and the NODA/COMP/POWF flags.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['pcf8573']
    tags = ['IC', 'Clock/timing']

    annotations = (
        ('data',    'Register access'),
        ('value',   'Decoded value'),
        ('status',  'Alarm / power-fail flags'),
        ('warning', 'Warning'),
    )
    annotation_rows = (
        ('data',     'Data',     (ANN_DATA, ANN_VALUE)),
        ('status',   'Status',   (ANN_STATUS,)),
        ('warnings', 'Warnings', (ANN_WARNING,)),
    )

    def put(self, ss, es, out, data):
        if out == self.out_ann and data[0] in (ANN_DATA, ANN_VALUE, ANN_STATUS):
            data = [data[0], _with_short(data[1])]
        super().put(ss, es, out, data)

    def __init__(self):
        self.reset()

    def reset(self):
        self.state = 'IDLE'   # IDLE | WAIT_MP | WRITE | READ | IGNORE
        self.control = 0      # control nibble of the last mode pointer (persists)
        self.address = 0      # address nibble, auto-incremented by data bytes
        self.bytes = []       # (address, ss, es, value) of the current data phase

    def start(self):
        self.out_ann = self.register(srd.OUTPUT_ANN)
        self.out_python = self.register(srd.OUTPUT_PYTHON)

    def _warn(self, ss, es, msg, short='WARN'):
        self.put(ss, es, self.out_ann, [ANN_WARNING, [msg, short]])

    def _mode_pointer(self, ss, es, mp):
        control = (mp >> 4) & 0x07
        address = mp & 0x07
        if mp & 0x88:
            self._warn(ss, es, 'Mode pointer 0x%02X has bit 7 or bit 3 set; the PCF8573 does not acknowledge it' % mp,
                       'MP?')
        if control == 7:
            self._warn(ss, es, 'Control 111 is not used', 'CTRL?')
        if control == 0:
            text = 'MODE 0x%02X: execute address, %s' % (mp, ADDRESS_NAMES[address])
        else:
            text = 'MODE 0x%02X: %s' % (mp, CONTROLS[control])
        self.put(ss, es, self.out_ann, [ANN_DATA, [text, 'MODE 0x%02X' % mp, 'MODE']])
        self.put(ss, es, self.out_python, ('CONTROL', mp))
        self.control = control
        self.address = address

    def _counter(self, rw, ss, es, v):
        a = self.address
        mask, low, high, label = FIELDS[a & 3]
        name = ADDRESS_NAMES[a]
        value = _bcd(v & mask)
        text = '%s %s = 0x%02X: %s %02d' % (rw, name, v, label, value)
        self.put(ss, es, self.out_ann, [ANN_DATA, [text, '%s %s %02d' % (rw, label, value), label]])
        self.put(ss, es, self.out_python, ('REG_READ' if rw == 'R' else 'REG_WRITE', (a, v)))
        if not _bcd_ok(v & mask):
            self._warn(ss, es, '%s 0x%02X is not valid BCD' % (name, v), 'BCD?')
        elif not low <= value <= high:
            self._warn(ss, es, '%s %d is outside %d-%d' % (name, value, low, high), 'RANGE')
        self.bytes.append((a, ss, es, v))
        self.address = _next_address(a)

    def _flags(self, ss, es, v):
        text = 'R flags = 0x%02X: %s' % (v, _flags_text(v))
        self.put(ss, es, self.out_ann, [ANN_DATA, [text, 'FLAGS 0x%02X' % v, 'FLG']])
        self.put(ss, es, self.out_python, ('FLAGS', v))
        if v & 0x02:
            self.put(ss, es, self.out_ann, [ANN_STATUS, ['COMP: alarm matched', 'COMP', 'C']])
        if v & 0x01:
            self.put(ss, es, self.out_ann, [ANN_STATUS, ['POWF: power failure, counters undefined', 'POWF', 'P']])

    def _groups(self, rw):
        """Show a transfer that covered hours..months of one register set as one value."""
        regs = {a: (ss, es, v) for a, ss, es, v in self.bytes}
        for base, label, short in ((0, 'time', 'TIME'), (4, 'alarm', 'ALM')):
            if all(base + i in regs for i in range(4)):
                h, m, d, mo = (regs[base + i][2] for i in range(4))
                text = '%s %s = %02d-%02d %02d:%02d' % (
                    rw, label, _bcd(mo & 0x1F), _bcd(d & 0x3F), _bcd(h & 0x3F), _bcd(m & 0x7F))
                self.put(regs[base][0], regs[base + 3][1], self.out_ann,
                         [ANN_VALUE, [text, text.split(' = ')[1], short]])

    def decode(self, ss, es, data):
        ptype, pdata = data

        if ptype in ('START', 'START REPEAT'):
            self.state = 'IDLE'
            self.bytes = []

        elif ptype == 'ADDRESS WRITE':
            self.state = 'WAIT_MP' if pdata in ADDRESSES else 'IGNORE'

        elif ptype == 'ADDRESS READ':
            if pdata in ADDRESSES:
                self.state = 'READ'
                self.bytes = []
            else:
                self.state = 'IGNORE'

        elif ptype == 'DATA WRITE':
            if self.state == 'WAIT_MP':
                self._mode_pointer(ss, es, pdata)
                self.state = 'WRITE'
            elif self.state == 'WRITE':
                if self.control == 0:
                    self._counter('W', ss, es, pdata)
                else:
                    self._warn(ss, es, 'Data byte 0x%02X after control "%s", which takes none (not acknowledged)'
                               % (pdata, CONTROLS[self.control]), 'NO DATA')

        elif ptype == 'DATA READ':
            if self.state == 'READ':
                if self.control == 1:
                    self._flags(ss, es, pdata)
                elif self.control == 0:
                    self._counter('R', ss, es, pdata)
                else:
                    self.put(ss, es, self.out_ann, [ANN_DATA, [
                        'R 0x%02X after control "%s"' % (pdata, CONTROLS[self.control]), 'R 0x%02X' % pdata, 'R']])

        elif ptype == 'STOP':
            if self.state in ('WRITE', 'READ') and self.bytes:
                self._groups('W' if self.state == 'WRITE' else 'R')
            self.state = 'IDLE'
            self.bytes = []
