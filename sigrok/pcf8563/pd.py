import sigrokdecode as srd

ADDR = 0x51
LAST_REG = 0x0F
TIME_FIRST = 0x02
TIME_LAST = 0x08

REGISTERS = {
    0x00: 'Control_status_1', 0x01: 'Control_status_2',
    0x02: 'VL_seconds', 0x03: 'Minutes', 0x04: 'Hours', 0x05: 'Days',
    0x06: 'Weekdays', 0x07: 'Century_months', 0x08: 'Years',
    0x09: 'Minute_alarm', 0x0A: 'Hour_alarm', 0x0B: 'Day_alarm', 0x0C: 'Weekday_alarm',
    0x0D: 'CLKOUT_control', 0x0E: 'Timer_control', 0x0F: 'Timer',
}

# Must-be-zero (N) bits per register (datasheet Table 4).
N_BITS = {
    0x00: 0x57, 0x01: 0xE0, 0x03: 0x80, 0x04: 0xC0, 0x05: 0xC0, 0x06: 0xF8,
    0x07: 0x60, 0x0A: 0x40, 0x0B: 0x40, 0x0C: 0x78, 0x0D: 0x7C, 0x0E: 0x7C,
}

# BCD masks of the BCD-coded registers.
BCD_MASKS = {0x02: 0x7F, 0x03: 0x7F, 0x04: 0x3F, 0x05: 0x3F, 0x07: 0x1F, 0x08: 0xFF,
             0x09: 0x7F, 0x0A: 0x3F, 0x0B: 0x3F}

WEEKDAY_NAMES = ('Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', '?')
CLKOUT_FREQS = ('32.768 kHz', '1.024 kHz', '32 Hz', '1 Hz')
TIMER_CLOCKS = ('4096 Hz', '64 Hz', '1 Hz', '1/60 Hz')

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


def _alarm(label, v, mask, bcd=True):
    if v & 0x80:
        return '%s ignored (AE = 1)' % label
    value = _bcd(v & mask) if bcd else v & mask
    if label == 'weekday':
        return 'weekday %d (%s), enabled (AE = 0)' % (value, WEEKDAY_NAMES[value])
    return '%s %02d, enabled (AE = 0)' % (label, value)


def _describe(reg, v):
    if reg == 0x00:
        parts = ['STOP' if v & 0x20 else 'running']
        if v & 0x80:
            parts.append('TEST1 (EXT_CLK test mode)')
        if v & 0x08:
            parts.append('TESTC')
        return ', '.join(parts)
    if reg == 0x01:
        return 'TI_TP=%s AF=%d TF=%d AIE=%d TIE=%d' % (
            'pulse' if v & 0x10 else 'level', (v >> 3) & 1, (v >> 2) & 1, (v >> 1) & 1, v & 1)
    if reg == 0x02:
        return 'second %02d, %s' % (_bcd(v & 0x7F), 'VL = 1 (integrity not guaranteed)' if v & 0x80 else 'VL = 0')
    if reg == 0x03:
        return 'minute %02d' % _bcd(v & 0x7F)
    if reg == 0x04:
        return 'hour %02d' % _bcd(v & 0x3F)
    if reg == 0x05:
        return 'day %02d' % _bcd(v & 0x3F)
    if reg == 0x06:
        return 'weekday %d (%s)' % (v & 7, WEEKDAY_NAMES[v & 7])
    if reg == 0x07:
        return 'month %02d, C = %d' % (_bcd(v & 0x1F), (v >> 7) & 1)
    if reg == 0x08:
        return 'year %02d' % _bcd(v)
    if reg == 0x09:
        return _alarm('minute', v, 0x7F)
    if reg == 0x0A:
        return _alarm('hour', v, 0x3F)
    if reg == 0x0B:
        return _alarm('day', v, 0x3F)
    if reg == 0x0C:
        return _alarm('weekday', v, 0x07, bcd=False)
    if reg == 0x0D:
        return 'CLKOUT %s' % (CLKOUT_FREQS[v & 3] if v & 0x80 else 'off (FE = 0)')
    if reg == 0x0E:
        return 'timer %s, source %s' % ('enabled (TE = 1)' if v & 0x80 else 'disabled', TIMER_CLOCKS[v & 3])
    return 'countdown %d' % v


class Decoder(srd.Decoder):
    api_version = 3
    id = 'pcf8563'
    name = 'PCF8563'
    longname = 'NXP PCF8563 real-time clock/calendar (I2C)'
    desc = 'Decode PCF8563 I2C transactions: BCD calendar, voltage-low flag, alarm, countdown timer and CLKOUT.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['pcf8563']
    tags = ['IC', 'Clock/timing']

    annotations = (
        ('data',    'Register access'),
        ('value',   'Decoded value'),
        ('status',  'Alarm / timer / voltage-low flags'),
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
        self.state = 'IDLE'   # IDLE | WAIT_REG | WRITE | READ | IGNORE
        self.ptr = 0          # register pointer
        self.bytes = []       # (reg, ss, es, value) of the current data phase

    def start(self):
        self.out_ann = self.register(srd.OUTPUT_ANN)
        self.out_python = self.register(srd.OUTPUT_PYTHON)

    def _warn(self, ss, es, msg, short='WARN'):
        self.put(ss, es, self.out_ann, [ANN_WARNING, [msg, short]])

    def _advance(self):
        self.ptr = 0x00 if self.ptr == LAST_REG else self.ptr + 1

    def _byte(self, rw, reg, ss, es, v):
        name = REGISTERS[reg]
        text = '%s %s [0x%02X] = 0x%02X: %s' % (rw, name, reg, v, _describe(reg, v))
        self.put(ss, es, self.out_ann, [ANN_DATA, [text, '%s %s 0x%02X' % (rw, name, v), name]])
        self.put(ss, es, self.out_python, ('REG_READ' if rw == 'R' else 'REG_WRITE', (reg, v)))
        mask = BCD_MASKS.get(reg)
        if mask is not None and not (reg in (0x09, 0x0A, 0x0B) and v & 0x80) and not _bcd_ok(v, mask):
            self._warn(ss, es, '%s 0x%02X is not valid BCD' % (name, v), 'BCD?')
        if rw == 'W':
            n = N_BITS.get(reg, 0)
            if v & n:
                self._warn(ss, es, '%s write sets must-be-zero bits 0x%02X' % (name, v & n), 'N BITS')
            return
        if reg == 0x01:
            if v & 0x08:
                self.put(ss, es, self.out_ann, [ANN_STATUS, ['AF: alarm matched', 'AF', 'A']])
            if v & 0x04:
                self.put(ss, es, self.out_ann, [ANN_STATUS, ['TF: timer period ended', 'TF', 'T']])
        elif reg == 0x02 and v & 0x80:
            self.put(ss, es, self.out_ann, [ANN_STATUS, ['VL: clock integrity not guaranteed', 'VL', 'VL']])

    def _groups(self, rw):
        """Annotate the multi-register values covered by this transaction."""
        regs = {r: (ss, es, v) for r, ss, es, v in self.bytes}
        time_regs = [r for r in regs if TIME_FIRST <= r <= TIME_LAST]
        if len(time_regs) == TIME_LAST - TIME_FIRST + 1:
            b = [regs[r][2] for r in range(TIME_FIRST, TIME_LAST + 1)]
            text = '%s time = %04d-%02d-%02d %02d:%02d:%02d %s%s%s' % (
                rw, 2000 + _bcd(b[6]), _bcd(b[5] & 0x1F), _bcd(b[3] & 0x3F), _bcd(b[2] & 0x3F),
                _bcd(b[1] & 0x7F), _bcd(b[0] & 0x7F), WEEKDAY_NAMES[b[4] & 7],
                ' VL' if b[0] & 0x80 else '', ' C=1' if b[5] & 0x80 else '')
            self.put(regs[TIME_FIRST][0], regs[TIME_LAST][1], self.out_ann,
                     [ANN_VALUE, [text, text.split(' = ')[1], 'TIME']])
        elif time_regs and rw == 'W':
            first, last = min(time_regs), max(time_regs)
            self._warn(regs[first][0], regs[last][1],
                       'Time registers written in a partial transaction (0x%02X-0x%02X); '
                       'write 0x02-0x08 in one transaction' % (first, last), 'SPLIT')
        if all(r in regs for r in range(0x09, 0x0D)):
            b = [regs[r][2] for r in range(0x09, 0x0D)]
            fields = []
            for label, v, mask in (('min', b[0], 0x7F), ('hour', b[1], 0x3F), ('day', b[2], 0x3F)):
                if not v & 0x80:
                    fields.append('%s=%02d' % (label, _bcd(v & mask)))
            if not b[3] & 0x80:
                fields.append('wd=%s' % WEEKDAY_NAMES[b[3] & 7])
            text = '%s alarm: %s' % (rw, ' '.join(fields) if fields else 'all fields disabled')
            self.put(regs[0x09][0], regs[0x0C][1], self.out_ann, [ANN_VALUE, [text, text.split(': ')[1], 'ALM']])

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
                if pdata > LAST_REG:
                    self._warn(ss, es, 'Register pointer 0x%02X is outside 0x00-0x0F' % pdata, 'PTR?')
                self.ptr = pdata & LAST_REG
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
