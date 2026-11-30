import sigrokdecode as srd

ADDR = 0x6F
RTCC_LAST = 0x1F
SRAM_FIRST = 0x20
SRAM_LAST = 0x5F
RESERVED = (0x09, 0x10, 0x17)

REGISTERS = {
    0x00: 'RTCSEC', 0x01: 'RTCMIN', 0x02: 'RTCHOUR', 0x03: 'RTCWKDAY', 0x04: 'RTCDATE', 0x05: 'RTCMTH',
    0x06: 'RTCYEAR', 0x07: 'CONTROL', 0x08: 'OSCTRIM', 0x09: 'reserved',
    0x0A: 'ALM0SEC', 0x0B: 'ALM0MIN', 0x0C: 'ALM0HOUR', 0x0D: 'ALM0WKDAY', 0x0E: 'ALM0DATE', 0x0F: 'ALM0MTH',
    0x10: 'reserved',
    0x11: 'ALM1SEC', 0x12: 'ALM1MIN', 0x13: 'ALM1HOUR', 0x14: 'ALM1WKDAY', 0x15: 'ALM1DATE', 0x16: 'ALM1MTH',
    0x17: 'reserved',
    0x18: 'PWRDNMIN', 0x19: 'PWRDNHOUR', 0x1A: 'PWRDNDATE', 0x1B: 'PWRDNMTH',
    0x1C: 'PWRUPMIN', 0x1D: 'PWRUPHOUR', 0x1E: 'PWRUPDATE', 0x1F: 'PWRUPMTH',
}
for _r in range(SRAM_FIRST, SRAM_LAST + 1):
    REGISTERS[_r] = 'SRAM[%d]' % (_r - SRAM_FIRST)

SQW_RATES = ('1 Hz', '4.096 kHz', '8.192 kHz', '32.768 kHz')
MATCHES = ('seconds', 'minutes', 'hours', 'weekday', 'date', 'reserved (101)', 'reserved (110)', 'all')
TRIM_FINE_PPM = 2.0 / (60 * 32768) * 1e6
TRIM_COARSE_PPM = 2.0 * 128 / 32768 * 1e6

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


def _bcd_ok(b, mask):
    v = b & mask
    return (v & 0x0F) <= 9 and (v >> 4) <= 9


def _hour(v):
    if v & 0x40:
        return '%02d %s (12-hour)' % (_bcd(v & 0x1F), 'PM' if v & 0x20 else 'AM')
    return '%02d' % _bcd(v & 0x3F)


def _hour24(v):
    if v & 0x40:
        return _bcd(v & 0x1F) % 12 + (12 if v & 0x20 else 0)
    return _bcd(v & 0x3F)


def _control(v):
    parts = []
    if v & 0x40:
        parts.append('SQWEN (%s)' % ('64 Hz coarse trim' if v & 0x04 else SQW_RATES[v & 3]))
    if v & 0x10:
        parts.append('ALM0EN')
    if v & 0x20:
        parts.append('ALM1EN')
    if not v & 0x70:
        parts.append('MFP GPO %s' % ('high' if v & 0x80 else 'low'))
    if v & 0x08:
        parts.append('EXTOSC')
    if v & 0x04:
        parts.append('CRSTRIM')
    return ', '.join(parts)


def _wkday(v):
    parts = ['WKDAY %d' % (v & 7)]
    parts.append('OSCRUN' if v & 0x20 else 'oscillator not running')
    if v & 0x10:
        parts.append('PWRFAIL')
    parts.append('VBATEN' if v & 0x08 else 'battery off')
    return ', '.join(parts)


def _alarm_wkday(v, index):
    parts = ['match %s' % MATCHES[(v >> 4) & 7], 'WKDAY %d' % (v & 7)]
    if index == 0:
        parts.append('ALMPOL %s' % ('high' if v & 0x80 else 'low'))
    if v & 0x08:
        parts.append('ALM%dIF' % index)
    return ', '.join(parts)


def _trim(v, coarse):
    n = v & 0x7F
    if n == 0:
        return 'trim off'
    ppm = (1 if v & 0x80 else -1) * n * (TRIM_COARSE_PPM if coarse else TRIM_FINE_PPM)
    return 'trim %s%d steps (%+.1f ppm, %s)' % ('+' if v & 0x80 else '-', n, ppm, 'coarse' if coarse else 'fine')


class Decoder(srd.Decoder):
    api_version = 3
    id = 'mcp7940n'
    name = 'MCP7940N'
    longname = 'MCP7940N battery-backed real-time clock (I2C)'
    desc = 'Decode MCP7940N I2C transactions: BCD calendar, alarms, MFP control, trimming, power-fail time-stamps and SRAM.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['mcp7940n']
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
        self.state = 'IDLE'        # IDLE | WAIT_REG | WRITE | READ | IGNORE
        self.ptr = 0               # register pointer
        self.bytes = []            # (reg, ss, es, value) of the current data phase
        self.control = 0x80        # last CONTROL value seen (power-up default)
        self.pwrfail_seen = False  # last RTCWKDAY read showed PWRFAIL set

    def start(self):
        self.out_ann = self.register(srd.OUTPUT_ANN)
        self.out_python = self.register(srd.OUTPUT_PYTHON)

    def _warn(self, ss, es, msg, short='WARN'):
        self.put(ss, es, self.out_ann, [ANN_WARNING, [msg, short]])

    def _advance(self):
        if self.ptr == RTCC_LAST:
            self.ptr = 0x00
        elif self.ptr == SRAM_LAST:
            self.ptr = SRAM_FIRST
        else:
            self.ptr += 1

    def _describe(self, reg, v):
        if reg >= SRAM_FIRST:
            return 'SRAM[%d] = 0x%02X' % (reg - SRAM_FIRST, v)
        if reg == 0x00:
            return 'second %02d, %s' % (_bcd(v & 0x7F), 'ST (oscillator enabled)' if v & 0x80 else 'ST = 0 (oscillator off)')
        if reg in (0x01, 0x0B, 0x12, 0x18, 0x1C):
            return 'minute %02d' % _bcd(v & 0x7F)
        if reg in (0x02, 0x0C, 0x13, 0x19, 0x1D):
            return 'hour %s' % _hour(v)
        if reg == 0x03:
            return _wkday(v)
        if reg in (0x04, 0x0E, 0x15, 0x1A, 0x1E):
            return 'date %02d' % _bcd(v & 0x3F)
        if reg == 0x05:
            return 'month %02d%s' % (_bcd(v & 0x1F), ', LPYR (leap year)' if v & 0x20 else '')
        if reg == 0x06:
            return 'year %02d' % _bcd(v)
        if reg == 0x07:
            return _control(v)
        if reg == 0x08:
            return _trim(v, bool(self.control & 0x04))
        if reg in (0x0A, 0x11):
            return 'second %02d' % _bcd(v & 0x7F)
        if reg in (0x0D, 0x14):
            return _alarm_wkday(v, 0 if reg == 0x0D else 1)
        if reg in (0x0F, 0x16):
            return 'month %02d' % _bcd(v & 0x1F)
        if reg in (0x1B, 0x1F):
            return 'month %02d, weekday %d' % (_bcd(v & 0x1F), v >> 5)
        return 'reserved'

    def _bcd_check(self, reg, ss, es, v):
        masks = {0x00: 0x7F, 0x01: 0x7F, 0x04: 0x3F, 0x05: 0x1F, 0x06: 0xFF,
                 0x0A: 0x7F, 0x0B: 0x7F, 0x0E: 0x3F, 0x0F: 0x1F,
                 0x11: 0x7F, 0x12: 0x7F, 0x15: 0x3F, 0x16: 0x1F}
        if reg in (0x02, 0x0C, 0x13):
            mask = 0x1F if v & 0x40 else 0x3F
        else:
            mask = masks.get(reg)
        if mask is not None and not _bcd_ok(v, mask):
            self._warn(ss, es, '%s 0x%02X is not valid BCD' % (REGISTERS[reg], v), 'BCD?')

    def _byte(self, rw, reg, ss, es, v):
        name = REGISTERS.get(reg, 'reg 0x%02X' % reg)
        text = '%s %s [0x%02X] = 0x%02X: %s' % (rw, name, reg, v, self._describe(reg, v))
        self.put(ss, es, self.out_ann, [ANN_DATA, [text, '%s %s 0x%02X' % (rw, name, v), name]])
        self.put(ss, es, self.out_python, ('REG_READ' if rw == 'R' else 'REG_WRITE', (reg, v)))
        if reg == 0x07:
            self.control = v
        if reg < SRAM_FIRST:
            self._bcd_check(reg, ss, es, v)
        if rw == 'R':
            if reg == 0x03:
                self.pwrfail_seen = bool(v & 0x10)
                if v & 0x10:
                    self.put(ss, es, self.out_ann, [ANN_STATUS, ['PWRFAIL: power failure logged', 'PWRFAIL', 'PF']])
            elif reg in (0x0D, 0x14) and v & 0x08:
                index = 0 if reg == 0x0D else 1
                self.put(ss, es, self.out_ann, [ANN_STATUS, ['ALM%dIF: alarm %d matched' % (index, index),
                                                             'ALM%dIF' % index, 'A%d' % index]])
            return
        if reg in RESERVED:
            self._warn(ss, es, 'Write to reserved register 0x%02X' % reg, 'RSVD')
        elif reg == 0x03:
            if self.pwrfail_seen and not v & 0x10:
                self._warn(ss, es, 'RTCWKDAY write clears PWRFAIL and the power-fail time-stamps', 'PWRFAIL CLR')
            self.pwrfail_seen = False
        elif reg in (0x0D, 0x14) and ((v >> 4) & 7) in (5, 6):
            self._warn(ss, es, 'Alarm mask code %d is reserved' % ((v >> 4) & 7), 'MSK?')

    def _groups(self, rw):
        """Annotate the multi-register values covered by this transaction."""
        regs = {r: (ss, es, v) for r, ss, es, v in self.bytes}
        if all(r in regs for r in range(0x00, 0x07)):
            b = [regs[r][2] for r in range(0x00, 0x07)]
            text = '%s time = %04d-%02d-%02d %02d:%02d:%02d WKDAY %d%s' % (
                rw, 2000 + _bcd(b[6]), _bcd(b[5] & 0x1F), _bcd(b[4] & 0x3F), _hour24(b[2]), _bcd(b[1] & 0x7F),
                _bcd(b[0] & 0x7F), b[3] & 7, '' if b[0] & 0x80 else ' (ST = 0)')
            self.put(regs[0x00][0], regs[0x06][1], self.out_ann, [ANN_VALUE, [text, text.split(' = ')[1], 'TIME']])
        for index, first in ((0, 0x0A), (1, 0x11)):
            if all(r in regs for r in range(first, first + 6)):
                b = [regs[r][2] for r in range(first, first + 6)]
                text = '%s alarm %d: match %s, %02d-%02d %02d:%02d:%02d WKDAY %d' % (
                    rw, index, MATCHES[(b[3] >> 4) & 7], _bcd(b[5] & 0x1F), _bcd(b[4] & 0x3F), _hour24(b[2]),
                    _bcd(b[1] & 0x7F), _bcd(b[0] & 0x7F), b[3] & 7)
                self.put(regs[first][0], regs[first + 5][1], self.out_ann,
                         [ANN_VALUE, [text, 'ALM%d %s' % (index, MATCHES[(b[3] >> 4) & 7]), 'ALM%d' % index]])
        for label, first in (('power-down', 0x18), ('power-up', 0x1C)):
            if all(r in regs for r in range(first, first + 4)):
                b = [regs[r][2] for r in range(first, first + 4)]
                text = '%s %s stamp: %02d-%02d %02d:%02d' % (
                    rw, label, _bcd(b[3] & 0x1F), _bcd(b[2] & 0x3F), _hour24(b[1]), _bcd(b[0] & 0x7F))
                self.put(regs[first][0], regs[first + 3][1], self.out_ann,
                         [ANN_VALUE, [text, text.split(': ')[1], 'PWR']])

    def decode(self, ss, es, data):
        ptype, pdata = data

        if ptype in ('START', 'START REPEAT'):
            self.state = 'IDLE'
            self.bytes = []

        elif ptype == 'ADDRESS WRITE':
            self.state = 'WAIT_REG' if pdata == ADDR else 'IGNORE'

        elif ptype == 'ADDRESS READ':
            if pdata == ADDR:
                self.state = 'READ'
                self.bytes = []
            else:
                self.state = 'IGNORE'

        elif ptype == 'DATA WRITE':
            if self.state == 'WAIT_REG':
                if pdata > SRAM_LAST:
                    self._warn(ss, es, 'Register pointer 0x%02X is outside 0x00-0x5F' % pdata, 'PTR?')
                self.ptr = pdata if pdata <= SRAM_LAST else pdata & SRAM_LAST
                self.put(ss, es, self.out_ann, [ANN_DATA, [
                    'POINTER 0x%02X: %s' % (pdata, REGISTERS.get(pdata, 'invalid')), 'PTR 0x%02X' % pdata, 'PTR']])
                self.state = 'WRITE'
            elif self.state == 'WRITE':
                self.bytes.append((self.ptr, ss, es, pdata))
                self._byte('W', self.ptr, ss, es, pdata)
                self._advance()

        elif ptype == 'DATA READ':
            if self.state == 'READ':
                self.bytes.append((self.ptr, ss, es, pdata))
                self._byte('R', self.ptr, ss, es, pdata)
                self._advance()

        elif ptype == 'STOP':
            if self.state in ('WRITE', 'READ') and self.bytes:
                self._groups('W' if self.state == 'WRITE' else 'R')
            self.state = 'IDLE'
            self.bytes = []
