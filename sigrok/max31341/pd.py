import sigrokdecode as srd

ADDR = 0x69
LAST_REG = 0x59
RAM_FIRST = 0x16
RAM_LAST = 0x55
MIN_SCL_HZ = 10000

REGISTERS = {
    0x00: 'Config_reg1', 0x01: 'Config_reg2', 0x02: 'Int_polarity_config', 0x03: 'Timer_config',
    0x04: 'Int_en_reg', 0x05: 'Int_status_reg',
    0x06: 'Seconds', 0x07: 'Minutes', 0x08: 'Hours', 0x09: 'Day', 0x0A: 'Date', 0x0B: 'Month', 0x0C: 'Year',
    0x0D: 'Alm1_sec', 0x0E: 'Alm1_min', 0x0F: 'Alm1_hrs', 0x10: 'Alm1day_date',
    0x11: 'Alm2_min', 0x12: 'Alm2_hrs', 0x13: 'Alm2day_date',
    0x14: 'Timer_Count', 0x15: 'Timer_Init',
    0x56: 'Pwr_mgmt_reg', 0x57: 'Trickle_reg', 0x58: 'Clock_sync_reg', 0x59: 'RevID_reg',
}
for _r in range(RAM_FIRST, RAM_LAST + 1):
    REGISTERS[_r] = 'Ram_Reg%d' % (_r - RAM_FIRST)

SQW_RATES = ('1 Hz', '4.096 kHz', '8.192 kHz', '32.768 kHz')
CLKIN_RATES = ('1 Hz', '50 Hz', '60 Hz', '32.768 kHz')
BREF = ('1.3 V', '1.7 V', '2.0 V', '2.2 V')
TIMER_RATES = ('1024 Hz', '256 Hz', '64 Hz', '16 Hz')
D_MODES = ('comparator', 'power management', 'reserved (10)', 'reserved (11)')
SYNC_DELAYS = ('external 1 Hz (< 1 s)', 'external 50/60 Hz / 32 kHz (< 100 ms)', 'internal (< 10 ms)', 'reserved (11)')
TRICKLE = {0x8: '3 kOhm + Schottky', 0xA: '6 kOhm + Schottky', 0xB: '11 kOhm + Schottky',
           0xC: '3 kOhm + diode + Schottky', 0xE: '6 kOhm + diode + Schottky', 0xF: '11 kOhm + diode + Schottky'}
FLAGS = ((0x80, 'LOS'), (0x40, 'OSF'), (0x20, 'ANA'), (0x10, 'EIF1'), (0x04, 'TIF'), (0x02, 'A2F'), (0x01, 'A1F'))
ENABLES = ((0x40, 'DOSF'), (0x20, 'ANA_IE'), (0x10, 'EIE1'), (0x04, 'TIE'), (0x02, 'A2IE'), (0x01, 'A1IE'))
WEEKDAYS = ('?', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun')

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


def _bits(v, table):
    names = [name for mask, name in table if v & mask]
    return ' '.join(names) if names else 'none'


def _config1(v):
    parts = ['ECLK (CLKIN %s)' % CLKIN_RATES[(v >> 4) & 3] if v & 0x80 else 'internal oscillator']
    parts.append('INTCN (INTB interrupt)' if v & 0x40 else 'CLKOUT %s' % SQW_RATES[(v >> 1) & 3])
    parts.append('oscillator off' if v & 0x08 else 'oscillator on')
    parts.append('running' if v & 0x01 else 'SWRSTN = 0 (digital reset)')
    return ', '.join(parts)


def _config2(v):
    parts = []
    if v & 0x40:
        parts.append('DATA_RETEN')
    parts.append('BREF %s' % BREF[(v >> 4) & 3])
    parts.append('timeout on' if v & 0x08 else 'timeout off')
    parts.append('Rd_RTC' if v & 0x04 else 'Rd_RTC = 0 (shows last written time)')
    if v & 0x02:
        parts.append('Set_RTC')
    return ', '.join(parts)


def _timer_config(v):
    parts = ['TE (counting)' if v & 0x10 else 'timer reset']
    if v & 0x20:
        parts.append('TPAUSE')
    if v & 0x04:
        parts.append('repeat')
    parts.append(TIMER_RATES[v & 3])
    return ', '.join(parts)


def _alarm_field(v, mask, unit):
    if v & 0x80:
        return '%s masked' % unit
    return '%s %02d' % (unit, _bcd(v & mask))


def _alarm_rate(masks, dydt, index):
    """Match rate for alarm 1 (masks M1..M4) or alarm 2 (masks M2..M4)."""
    if index == 1:
        m1, m2, m3, m4 = masks
        table = {(1, 1, 1, 1): 'once per second', (0, 1, 1, 1): 'seconds match',
                 (0, 0, 1, 1): 'minutes and seconds match', (0, 0, 0, 1): 'hours, minutes and seconds match'}
        key = (m1, m2, m3, m4)
    else:
        m2, m3, m4 = masks
        table = {(1, 1, 1): 'once per minute', (0, 1, 1): 'minutes match',
                 (0, 0, 1): 'hours and minutes match'}
        key = (m2, m3, m4)
    if key in table:
        return table[key]
    if all(m == 0 for m in key):
        return 'day and time match' if dydt else 'date and time match'
    return None


class Decoder(srd.Decoder):
    api_version = 3
    id = 'max31341'
    name = 'MAX31341'
    longname = 'MAX31341 low-current real-time clock (I2C)'
    desc = 'Decode MAX31341 I2C transactions: BCD calendar, alarms, countdown timer, configuration, power management and RAM.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['max31341']
    tags = ['IC', 'Clock/timing']

    annotations = (
        ('data',    'Register access'),
        ('value',   'Decoded value'),
        ('status',  'Interrupt / status flags'),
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
        self.config2 = 0x0C        # last Config_reg2 value seen (power-up default)
        self.timer_config = 0x00   # last Timer_config value seen
        self.time_pending = None   # (ss, es) of a time write awaiting a Set_RTC 0 -> 1 pulse
        self.samplerate = None
        self.slow_warned = False

    def start(self):
        self.out_ann = self.register(srd.OUTPUT_ANN)
        self.out_python = self.register(srd.OUTPUT_PYTHON)

    def metadata(self, key, value):
        if key == srd.SRD_CONF_SAMPLERATE:
            self.samplerate = value

    def _warn(self, ss, es, msg, short='WARN'):
        self.put(ss, es, self.out_ann, [ANN_WARNING, [msg, short]])

    def _flush_time_pending(self):
        if self.time_pending is not None:
            ss, es = self.time_pending
            self._warn(ss, es, 'Time registers written without a following Set_RTC 0 -> 1 pulse (time not loaded)',
                       'NO Set_RTC')
            self.time_pending = None

    def _describe(self, reg, v):
        if reg == 0x00:
            return _config1(v)
        if reg == 0x01:
            return _config2(v)
        if reg == 0x02:
            return 'AIN %s edge, D1 %s edge' % ('rising' if v & 0x40 else 'falling', 'rising' if v & 0x20 else 'falling')
        if reg == 0x03:
            return _timer_config(v)
        if reg == 0x04:
            return _bits(v, ENABLES)
        if reg == 0x05:
            return _bits(v, FLAGS)
        if reg == 0x06:
            return 'second %02d' % _bcd(v & 0x7F)
        if reg == 0x07:
            return 'minute %02d' % _bcd(v & 0x7F)
        if reg == 0x08:
            return 'hour %02d' % _bcd(v & 0x3F)
        if reg == 0x09:
            return 'weekday %d (%s)' % (v & 7, WEEKDAYS[v & 7])
        if reg == 0x0A:
            return 'date %02d' % _bcd(v & 0x3F)
        if reg == 0x0B:
            return 'month %02d%s' % (_bcd(v & 0x1F), ', century' if v & 0x80 else '')
        if reg == 0x0C:
            return 'year %02d' % _bcd(v)
        if reg in (0x0D, 0x0E):
            return _alarm_field(v, 0x7F, 'second' if reg == 0x0D else 'minute')
        if reg == 0x11:
            return _alarm_field(v, 0x7F, 'minute')
        if reg in (0x0F, 0x12):
            return _alarm_field(v, 0x3F, 'hour')
        if reg in (0x10, 0x13):
            return _alarm_field(v, 0x3F, 'day' if v & 0x40 else 'date')
        if reg == 0x14:
            return 'count %d' % v
        if reg == 0x15:
            return 'init %d' % v
        if reg == 0x56:
            if v & 0x04:
                supply = 'manual: %s' % ('AIN' if v & 0x08 else 'VCC')
            else:
                supply = 'automatic supply'
            return '%s, %s' % (D_MODES[v & 3], supply)
        if reg == 0x57:
            return 'trickle %s' % TRICKLE.get(v & 0x0F, 'off')
        if reg == 0x58:
            return 'sync %s' % SYNC_DELAYS[v & 3]
        if reg == 0x59:
            return 'REVID 0x%X' % (v >> 4)
        return 'RAM[%d] = 0x%02X' % (reg - RAM_FIRST, v)

    def _byte(self, rw, reg, ss, es, v):
        name = REGISTERS.get(reg, 'reg 0x%02X' % reg)
        text = '%s %s [0x%02X] = 0x%02X: %s' % (rw, name, reg, v, self._describe(reg, v))
        self.put(ss, es, self.out_ann, [ANN_DATA, [text, '%s %s 0x%02X' % (rw, name, v), name]])
        self.put(ss, es, self.out_python, ('REG_READ' if rw == 'R' else 'REG_WRITE', (reg, v)))
        if reg == 0x05 and rw == 'R' and v:
            self.put(ss, es, self.out_ann, [ANN_STATUS, ['Flags: %s (cleared by this read)' % _bits(v, FLAGS),
                                                         _bits(v, FLAGS), 'FLAGS']])
        if rw != 'W':
            return
        if reg == 0x01:
            if v & 0x02 and not self.config2 & 0x02:
                self.time_pending = None
                self.put(ss, es, self.out_ann, [ANN_STATUS, ['Set_RTC 0 -> 1: time registers loaded', 'Set_RTC',
                                                             'SET']])
            self.config2 = v
        elif reg == 0x03:
            if v & 0x20 and not v & 0x10:
                self._warn(ss, es, 'TPAUSE set with TE = 0 (pause is only valid while counting)', 'TPAUSE/TE')
            self.timer_config = v
        elif reg == 0x08 and v & 0x40:
            self._warn(ss, es, 'Hours bit 6 must be 0 (24-hour mode only)', 'H BIT6')
        elif reg == 0x15 and self.timer_config & 0x10:
            self._warn(ss, es, 'Timer_Init written while TE = 1 (only allowed with the timer reset)', 'INIT/TE')
        elif reg == 0x56 and v & 0x02:
            self._warn(ss, es, 'D_MODE %s is reserved' % ('10' if v & 3 == 2 else '11'), 'D_MODE?')
        elif reg == 0x58 and v & 3 == 3:
            self._warn(ss, es, 'SYNC_DELAY 11 is reserved', 'SYNC?')
        elif reg in (0x05, 0x14, 0x59):
            self._warn(ss, es, '%s is read-only' % REGISTERS[reg], 'RO')

    def _groups(self, rw):
        """Annotate the multi-register values covered by this transaction."""
        regs = {r: (ss, es, v) for r, ss, es, v in self.bytes}
        if all(r in regs for r in range(0x06, 0x0D)):
            b = [regs[r][2] for r in range(0x06, 0x0D)]
            year = 2000 + _bcd(b[6]) + (100 if b[5] & 0x80 else 0)
            text = '%s time = %04d-%02d-%02d %02d:%02d:%02d %s' % (
                rw, year, _bcd(b[5] & 0x1F), _bcd(b[4] & 0x3F), _bcd(b[2] & 0x3F), _bcd(b[1] & 0x7F),
                _bcd(b[0] & 0x7F), WEEKDAYS[b[3] & 7])
            self.put(regs[0x06][0], regs[0x0C][1], self.out_ann, [ANN_VALUE, [text, text.split(' = ')[1], 'TIME']])
        if rw == 'W' and any(0x06 <= r <= 0x0C for r in regs):
            self._flush_time_pending()
            first = min(r for r in regs if 0x06 <= r <= 0x0C)
            last = max(r for r in regs if 0x06 <= r <= 0x0C)
            self.time_pending = (regs[first][0], regs[last][1])
        for index, first, last in ((1, 0x0D, 0x10), (2, 0x11, 0x13)):
            if all(r in regs for r in range(first, last + 1)):
                b = [regs[r][2] for r in range(first, last + 1)]
                masks = tuple((x >> 7) & 1 for x in b)
                dydt = (b[-1] >> 6) & 1
                rate = _alarm_rate(masks, dydt, index)
                ss, es = regs[first][0], regs[last][1]
                if rate is None:
                    self._warn(ss, es, 'Alarm %d mask combination not in the rate table (illogical operation)' % index,
                               'ALM%d?' % index)
                    rate = 'invalid mask combination'
                self.put(ss, es, self.out_ann, [ANN_VALUE, ['%s alarm %d: %s' % (rw, index, rate),
                                                            'ALM%d %s' % (index, rate), 'ALM%d' % index]])

    def _check_scl(self, bits):
        if self.samplerate is None or self.slow_warned or len(bits) < 2:
            return
        ss = min(b[1] for b in bits)
        es = max(b[2] for b in bits)
        period = (es - ss) / float(len(bits))
        if period > 0 and self.samplerate / period < MIN_SCL_HZ:
            self.slow_warned = True
            self._warn(ss, es, 'SCL about %.1f kHz is below 10 kHz: the 25-35 ms bus timeout may reset the interface'
                       % (self.samplerate / period / 1000.0), 'SCL<10k')

    def decode(self, ss, es, data):
        ptype, pdata = data

        if ptype in ('START', 'START REPEAT'):
            self.state = 'IDLE'
            self.bytes = []

        elif ptype == 'BITS':
            if self.state != 'IGNORE':
                self._check_scl(pdata)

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
                    self._warn(ss, es, 'Register pointer 0x%02X is outside 0x00-0x59' % pdata, 'PTR?')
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
                if self.ptr == 0x06 and not self.bytes:
                    self._flush_time_pending()
                self.bytes.append((self.ptr, ss, es, pdata))
                self._byte('R', self.ptr, ss, es, pdata)
                self.ptr = (self.ptr + 1) % (LAST_REG + 1)

        elif ptype == 'STOP':
            if self.state in ('WRITE', 'READ') and self.bytes:
                self._groups('W' if self.state == 'WRITE' else 'R')
            self.state = 'IDLE'
            self.bytes = []
