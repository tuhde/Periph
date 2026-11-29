import sigrokdecode as srd

ADDR = 0x68

REGISTERS = {
    0x00: 'TOD0', 0x01: 'TOD1', 0x02: 'TOD2', 0x03: 'TOD3',
    0x04: 'WDALM0', 0x05: 'WDALM1', 0x06: 'WDALM2',
    0x07: 'CONTROL', 0x08: 'STATUS',
}
LAST_REG = 0x08

SQW_RATES = ('1 Hz', '4.096 kHz', '8.192 kHz', '32.768 kHz')

ANN_DATA = 0
ANN_VALUE = 1
ANN_WARNING = 2


def _with_short(strings):
    """Data annotations carry >= 3 tiers (long, medium, short); if a call site
    supplied fewer, derive the missing tier from the existing text so a narrow
    PulseView zoom still has something to show."""
    strings = list(strings)
    while 0 < len(strings) < 3:
        strings.append(strings[-1].split()[0][:8])
    return strings


def _civil(seconds):
    """UTC (year, month, day, hour, minute, second) for a Unix time."""
    days, rem = divmod(seconds, 86400)
    z = days + 719468
    era = z // 146097
    doe = z - era * 146097
    yoe = (doe - doe // 1460 + doe // 36524 - doe // 146096) // 365
    doy = doe - (365 * yoe + yoe // 4 - yoe // 100)
    mp = (5 * doy + 2) // 153
    day = doy - (153 * mp + 2) // 5 + 1
    month = mp + 3 if mp < 10 else mp - 9
    year = yoe + era * 400 + (1 if month <= 2 else 0)
    return year, month, day, rem // 3600, (rem // 60) % 60, rem % 60


def _control(v):
    parts = ['EOSC (oscillator stopped)' if v & 0x80 else 'oscillator on']
    parts.append('WACE' if v & 0x40 else 'counter off (RAM)')
    parts.append('watchdog' if v & 0x20 else 'alarm')
    if v & 0x08:
        parts.append('INTCN (interrupt)')
    else:
        parts.append('square wave %s' % SQW_RATES[(v >> 1) & 3])
    if v & 0x01:
        parts.append('AIE')
    return ' '.join(parts)


def _status(v):
    names = []
    if v & 0x80:
        names.append('OSF')
    if v & 0x01:
        names.append('AF')
    return ' '.join(names) if names else 'none'


class Decoder(srd.Decoder):
    api_version = 3
    id = 'ds1371'
    name = 'DS1371'
    longname = 'DS1371 32-bit binary counter watchdog clock (I2C)'
    desc = 'Decode DS1371 I2C transactions: the 32-bit seconds counter, the watchdog/alarm counter, CONTROL and STATUS.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['ds1371']
    tags = ['IC', 'Clock/timing']

    annotations = (
        ('data',    'Register access'),
        ('value',   'Decoded value'),
        ('warning', 'Warning'),
    )
    annotation_rows = (
        ('data',     'Registers', (ANN_DATA,)),
        ('values',   'Values',    (ANN_VALUE,)),
        ('warnings', 'Warnings',  (ANN_WARNING,)),
    )

    def put(self, ss, es, out, data):
        if out == self.out_ann and data[0] in (ANN_DATA, ANN_VALUE):
            data = [data[0], _with_short(data[1])]
        super().put(ss, es, out, data)

    def __init__(self):
        self.reset()

    def reset(self):
        self.state = 'IDLE'      # IDLE | WAIT_REG | WRITE | READ | IGNORE
        self.ptr = 0             # register pointer
        self.bytes = []          # (reg, ss, es, value) of the current data phase
        self.control = 0x06      # last CONTROL value seen (power-up default)

    def start(self):
        self.out_ann = self.register(srd.OUTPUT_ANN)
        self.out_python = self.register(srd.OUTPUT_PYTHON)

    def _warn(self, ss, es, msg, short='WARN'):
        self.put(ss, es, self.out_ann, [ANN_WARNING, [msg, short]])

    def _byte(self, rw, reg, ss, es, v):
        name = REGISTERS[reg]
        text = '%s %s [0x%02X] = 0x%02X' % (rw, name, reg, v)
        if reg == 0x07:
            text += ': ' + _control(v)
        elif reg == 0x08:
            text += ': ' + _status(v)
        self.put(ss, es, self.out_ann, [ANN_DATA, [text, '%s %s 0x%02X' % (rw, name, v), name]])
        self.put(ss, es, self.out_python, ('REG_READ' if rw == 'R' else 'REG_WRITE', (reg, v)))
        if reg == 0x07:
            if rw == 'W':
                if v & 0x10:
                    self._warn(ss, es, 'CONTROL bit 4 is reserved (reads 0)', 'RSVD')
                if v & 0x01 and not v & 0x40:
                    self._warn(ss, es, 'AIE set with WACE = 0: the alarm/watchdog cannot fire', 'AIE/WACE')
            self.control = v
        elif reg == 0x08 and rw == 'W':
            if v & 0x01:
                self._warn(ss, es, 'STATUS write with AF = 1 is ignored (AF can only be cleared)', 'AF=1')
            if v & 0x7E:
                self._warn(ss, es, 'STATUS bits 6:1 are reserved', 'RSVD')

    def _groups(self, rw):
        """Annotate the counter values covered by this transaction."""
        regs = {r: (ss, es, v) for r, ss, es, v in self.bytes}
        if all(r in regs for r in range(0x00, 0x04)):
            s = sum(regs[r][2] << (8 * r) for r in range(4))
            y, mo, d, h, mi, sec = _civil(s)
            self.put(regs[0][0], regs[3][1], self.out_ann, [ANN_VALUE, [
                '%s counter = %d s = %04d-%02d-%02dT%02d:%02d:%02dZ' % (rw, s, y, mo, d, h, mi, sec),
                'TOD %d' % s, 'TOD']])
        if all(r in regs for r in range(0x04, 0x07)):
            c = sum(regs[r][2] << (8 * (r - 4)) for r in range(0x04, 0x07))
            if self.control & 0x20:
                text = '%s watchdog = %d ticks = %.4f s' % (rw, c, c / 4096.0)
            else:
                text = '%s alarm period = %d s' % (rw, c)
            if not self.control & 0x40:
                text += ' (WACE = 0: RAM)'
            self.put(regs[4][0], regs[6][1], self.out_ann, [ANN_VALUE, [text, 'WDALM %d' % c, 'WDALM']])
        if rw == 'R' and any(r in regs for r in range(0x04, 0x07)) and self.control & 0x60 == 0x60:
            r = min(x for x in regs if 0x04 <= x <= 0x06)
            self._warn(regs[r][0], regs[r][1], 'Reading the watchdog counter reloads (feeds) the watchdog', 'FEED')

    def decode(self, ss, es, data):
        ptype, pdata = data

        if ptype in ('START', 'START REPEAT'):
            self.state = 'IDLE'
            self.bytes = []

        elif ptype == 'ADDRESS WRITE':
            self.state = 'WAIT_REG' if pdata == ADDR else 'IGNORE'

        elif ptype == 'ADDRESS READ':
            self.state = 'READ' if pdata == ADDR else 'IGNORE'
            self.bytes = []

        elif ptype == 'DATA WRITE':
            if self.state == 'WAIT_REG':
                if pdata > LAST_REG:
                    self._warn(ss, es, 'Register pointer 0x%02X is outside 0x00-0x08' % pdata, 'PTR?')
                self.ptr = pdata % (LAST_REG + 1)
                self.put(ss, es, self.out_ann, [ANN_DATA, [
                    'POINTER 0x%02X: %s' % (pdata, REGISTERS.get(pdata, 'invalid')), 'PTR 0x%02X' % pdata, 'PTR']])
                self.state = 'WRITE'
            elif self.state == 'WRITE':
                self.bytes.append((self.ptr, ss, es, pdata))
                self._byte('W', self.ptr, ss, es, pdata)
                self.ptr = (self.ptr + 1) % (LAST_REG + 1)

        elif ptype == 'DATA READ':
            if self.state == 'READ':
                self.bytes.append((self.ptr, ss, es, pdata))
                self._byte('R', self.ptr, ss, es, pdata)
                self.ptr = (self.ptr + 1) % (LAST_REG + 1)

        elif ptype == 'STOP':
            if self.state in ('WRITE', 'READ') and self.bytes:
                self._groups('W' if self.state == 'WRITE' else 'R')
            self.state = 'IDLE'
            self.bytes = []
