import sigrokdecode as srd

ADDRS = {0x68}

REGISTERS = {
    0x00: 'SECONDS', 0x01: 'MINUTES', 0x02: 'HOURS',
    0x03: 'DAY',     0x04: 'DATE',    0x05: 'MONTH',
    0x06: 'YEAR',    0x07: 'CONTROL',
}
TIME_REGS = range(0x00, 0x07)
REG_CONTROL = 0x07
RAM_FIRST = 0x08
RAM_LAST = 0x3F

WEEKDAY_NAMES = ('Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun')  # driver convention, 1 = Monday
SQW_RATES = ('1 Hz', '4.096 kHz', '8.192 kHz', '32.768 kHz')

# (mask, low, high) for the BCD validity check of each time register (HOURS handled separately).
BCD_LIMITS = {
    0x00: (0x7F, 0, 59), 0x01: (0x7F, 0, 59),
    0x04: (0x3F, 1, 31), 0x05: (0x1F, 1, 12), 0x06: (0xFF, 0, 99),
}

MAX_SCL_HZ = 100000
SCL_TOLERANCE = 1.05   # bit-width estimate jitter margin

ANN_DATA     = 0
ANN_STATUS   = 1
ANN_RAM      = 2
ANN_DATETIME = 3
ANN_WARNING  = 4


def _bcd(byte):
    return (byte >> 4) * 10 + (byte & 0x0F)


def _bcd_digits_ok(value):
    return (value & 0x0F) <= 9 and (value >> 4) <= 9


def _hour(byte):
    """(hour 0-23, mode text) of a HOURS byte."""
    if byte & 0x40:
        h12 = _bcd(byte & 0x1F)
        pm = bool(byte & 0x20)
        return h12 % 12 + (12 if pm else 0), '12h %02d %s' % (h12, 'PM' if pm else 'AM')
    return _bcd(byte & 0x3F), '24h'


def _bcd_valid(reg, byte):
    if reg == 0x03:
        return 1 <= (byte & 0x07) <= 7 and not byte & 0xF8
    if reg == 0x02:
        if byte & 0x40:
            value = byte & 0x1F
            return _bcd_digits_ok(value) and 1 <= _bcd(value) <= 12
        value = byte & 0x3F
        return _bcd_digits_ok(value) and _bcd(value) <= 23
    mask, low, high = BCD_LIMITS[reg]
    value = byte & mask
    return _bcd_digits_ok(value) and low <= _bcd(value) <= high


def _decode_value(reg, byte):
    """Register-specific decode text for the time registers (data row)."""
    if reg == 0x00:
        return 'Seconds=%02d CH=%d%s' % (_bcd(byte & 0x7F), (byte >> 7) & 1,
                                         ' (oscillator halted)' if byte & 0x80 else '')
    if reg == 0x01:
        return 'Minutes=%02d' % _bcd(byte & 0x7F)
    if reg == 0x02:
        hour, mode = _hour(byte)
        return 'Hours=%02d (%s)' % (hour, mode)
    if reg == 0x03:
        day = byte & 0x07
        return 'Day=%d (%s)' % (day, WEEKDAY_NAMES[day - 1] if 1 <= day <= 7 else '?')
    if reg == 0x04:
        return 'Date=%02d' % _bcd(byte & 0x3F)
    if reg == 0x05:
        return 'Month=%02d' % _bcd(byte & 0x1F)
    if reg == 0x06:
        return 'Year=20%02d' % _bcd(byte)
    return '0x%02X' % byte


def _decode_control(byte):
    if byte & 0x10:
        return 'OUT=%d SQWE=1 RS=%d (square wave %s)' % ((byte >> 7) & 1, byte & 0x03, SQW_RATES[byte & 0x03])
    return 'OUT=%d SQWE=0 RS=%d (SQW/OUT static %s)' % ((byte >> 7) & 1, byte & 0x03,
                                                       'high' if byte & 0x80 else 'low')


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
        while n < len(text) and (text[n].isalnum() or text[n] in '_\u2192'):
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
    id = 'periph_ds1307'
    name = 'DS1307 (Periph)'
    longname = 'Maxim DS1307 real-time clock'
    desc = 'Decode DS1307 I2C register read/write transactions.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['ds1307']
    tags = ['IC', 'Clock/timing']

    annotations = (
        ('data',     'Register data'),
        ('status',   'Control register'),
        ('ram',      'Battery-backed RAM'),
        ('datetime', 'Decoded date/time'),
        ('warning',  'Warning'),
    )
    annotation_rows = (
        ('data',     'Data',      (ANN_DATA,)),
        ('status',   'Status',    (ANN_STATUS,)),
        ('ram',      'RAM',       (ANN_RAM,)),
        ('datetime', 'Date/time', (ANN_DATETIME,)),
        ('warnings', 'Warnings',  (ANN_WARNING,)),
    )

    def put(self, ss, es, out, data):
        if out == self.out_ann:
            tiered = self.__dict__.get('_tiered')
            if tiered is None:
                tiered = self._tiered = {
                    c for rid, _title, classes in self.annotation_rows
                    if rid not in ('timing', 'warnings') for c in classes}
            if data[0] in tiered:
                data = [data[0], _with_short(data[1])]
                self._mirror_python(ss, es)
        super().put(ss, es, out, data)

    def _mirror_python(self, ss, es):
        """OUTPUT_PYTHON mirror of each transaction-level data annotation:
        ('REG_READ' | 'REG_WRITE', (register, bytes)), or
        ('I2C_READ' | 'I2C_WRITE', (address, bytes)) for chips without a register pointer."""
        out_py = self.__dict__.get('out_python')
        if out_py is None or self.__dict__.get('_py_span') == (ss, es):
            return
        self._py_span = (ss, es)
        try:
            buf = bytes(b & 0xFF for b in getattr(self, 'databuf', None) or ())
        except TypeError:
            return
        rw = 'READ' if getattr(self, 'is_read', False) else 'WRITE'
        reg = getattr(self, 'reg_ptr', None)
        if reg is None:
            reg = getattr(self, 'reg_byte', None)
        if reg is not None:
            super().put(ss, es, out_py, ('REG_' + rw, (reg, buf)))
        else:
            super().put(ss, es, out_py, ('I2C_' + rw, (getattr(self, 'addr', None), buf)))

    def __init__(self):
        self.reset()

    def reset(self):
        self.mode = 'IDLE'       # IDLE | WRITE_PENDING_REG | WRITE_STREAM | READ_STREAM | IGNORE
        self.ptr = None          # current register pointer for the active stream
        self.saved_ptr = None    # pointer remembered across STOP/START (reads resume here)
        self.txn_ss = None       # sample of the current transaction's START
        self.time_bytes = {}     # time register -> byte seen in the current transaction
        self.seconds_write_ss = None  # sample of the SECONDS data byte in a write transaction
        self.window_warned = False
        self.scl_warned = False
        self.samplerate = None
        self.rw = None

    def start(self):
        self.out_ann = self.register(srd.OUTPUT_ANN)
        self.out_python = self.register(srd.OUTPUT_PYTHON)

    def metadata(self, key, value):
        if key == srd.SRD_CONF_SAMPLERATE:
            self.samplerate = value

    def _warn(self, ss, es, msg, code):
        self.put(ss, es, self.out_ann, [ANN_WARNING, [msg, code]])

    def _check_scl(self, bits):
        """Estimate SCL from the bit cells of one byte and warn once per transaction above 100 kHz."""
        if not self.samplerate or self.scl_warned or self.mode == 'IGNORE' or len(bits) < 2:
            return
        widths = sorted(es - ss for _bit, ss, es in bits if es > ss)
        if not widths:
            return
        period = widths[len(widths) // 2]
        hz = self.samplerate / period
        if hz > MAX_SCL_HZ * SCL_TOLERANCE:
            ss, es = bits[-1][1], bits[0][2]
            self._warn(min(ss, es), max(ss, es),
                       'SCL about %.0f kHz - the DS1307 supports 100 kHz only' % (hz / 1000.0), 'SCL')
            self.scl_warned = True

    def _check_write_window(self, ss, es, reg):
        """The divider chain resets on the SECONDS write; the other time registers must follow
        within one second."""
        if reg == 0x00:
            self.seconds_write_ss = ss
            self.window_warned = False
            return
        if (reg in TIME_REGS and self.seconds_write_ss is not None and self.samplerate
                and not self.window_warned
                and (ss - self.seconds_write_ss) / self.samplerate > 1.0):
            self._warn(self.seconds_write_ss, es,
                       '%s written more than 1 s after SECONDS - the clock may have advanced in between'
                       % REGISTERS[reg], 'WINDOW')
            self.window_warned = True

    def _emit(self, ss, es, reg, byte, rw):
        if RAM_FIRST <= reg <= RAM_LAST:
            offset = reg - RAM_FIRST
            char = chr(byte) if 0x20 <= byte < 0x7F else '.'
            self.put(ss, es, self.out_ann,
                     [ANN_RAM, ['%s RAM[%d] [0x%02X] 0x%02X \'%s\'' % (rw, offset, reg, byte, char),
                                '%s RAM[%d] 0x%02X' % (rw, offset, byte),
                                '%s 0x%02X' % (rw, byte)]])
            self.put(ss, es, self.out_python, ('RAM', (rw, offset, byte)))
            return
        name = REGISTERS[reg]
        if reg in TIME_REGS:
            self.time_bytes[reg] = byte
            if rw == 'W':
                self._check_write_window(ss, es, reg)
            if not _bcd_valid(reg, byte):
                self._warn(ss, es, 'Illogical BCD value 0x%02X in %s' % (byte, name), 'BCD')
            text = _decode_value(reg, byte)
            self.put(ss, es, self.out_ann,
                     [ANN_DATA, ['%s %s [0x%02X] %s' % (rw, name, reg, text),
                                 '%s %s 0x%02X' % (rw, name, byte),
                                 '%s 0x%02X' % (rw, reg)]])
            self.put(ss, es, self.out_python, ('DATA', (rw, reg, byte)))
            return
        text = _decode_control(byte)
        self.put(ss, es, self.out_ann,
                 [ANN_STATUS, ['%s %s [0x%02X] %s' % (rw, name, reg, text),
                               '%s %s 0x%02X' % (rw, name, byte),
                               '%s 0x%02X' % (rw, byte)]])
        self.put(ss, es, self.out_python, ('STATUS', (rw, reg, byte)))

    def _emit_datetime(self, es, rw):
        """After a transaction that covered all seven time registers, annotate the combined
        YYYY-MM-DD hh:mm:ss value (24-hour) over the whole transaction."""
        t = self.time_bytes
        if self.txn_ss is None or any(r not in t for r in TIME_REGS):
            return
        hour, mode = _hour(t[0x02])
        text = '20%02d-%02d-%02d %02d:%02d:%02d' % (
            _bcd(t[0x06]), _bcd(t[0x05] & 0x1F), _bcd(t[0x04] & 0x3F),
            hour, _bcd(t[0x01] & 0x7F), _bcd(t[0x00] & 0x7F))
        flags = []
        if t[0x00] & 0x80:
            flags.append('CH')
        if mode != '24h':
            flags.append('12h')
        suffix = (' [%s]' % ' '.join(flags)) if flags else ''
        self.put(self.txn_ss, es, self.out_ann,
                 [ANN_DATETIME, ['%s %s%s' % ('Set' if rw == 'W' else 'Read', text, suffix), text, text[11:]]])
        self.put(self.txn_ss, es, self.out_python, ('DATETIME', (rw, text)))

    def _advance(self):
        self.ptr = (self.ptr + 1) & 0x3F   # wraps from 0x3F to 0x00
        self.saved_ptr = self.ptr

    def decode(self, ss, es, data):
        ptype, pdata = data

        if ptype == 'BITS':
            self._check_scl(pdata)

        elif ptype == 'START':
            self.mode = 'IDLE'
            self.txn_ss = ss
            self.time_bytes = {}
            self.seconds_write_ss = None
            self.scl_warned = False
            self.rw = None

        elif ptype == 'START REPEAT':
            self.mode = 'IDLE'

        elif ptype == 'ADDRESS WRITE':
            self.mode = 'WRITE_PENDING_REG' if pdata in ADDRS else 'IGNORE'

        elif ptype == 'ADDRESS READ':
            if pdata in ADDRS:
                self.ptr = self.saved_ptr if self.saved_ptr is not None else 0x00
                self.mode = 'READ_STREAM'
                self.time_bytes = {}
            else:
                self.mode = 'IGNORE'

        elif ptype == 'DATA WRITE':
            if self.mode == 'WRITE_PENDING_REG':
                self.ptr = pdata & 0x3F
                self.saved_ptr = self.ptr
                self.mode = 'WRITE_STREAM'
                name = REGISTERS.get(self.ptr, 'RAM[%d]' % (self.ptr - RAM_FIRST))
                self.put(ss, es, self.out_ann,
                         [ANN_DATA, ['Pointer → %s (0x%02X)' % (name, pdata),
                                     'PTR 0x%02X' % pdata,
                                     'P%02X' % pdata]])
                if pdata > RAM_LAST:
                    self._warn(ss, es, 'Pointer 0x%02X is outside the 0x00-0x3F map' % pdata, 'RANGE')
            elif self.mode == 'WRITE_STREAM':
                self.rw = 'W'
                self._emit(ss, es, self.ptr, pdata, 'W')
                self._advance()

        elif ptype == 'DATA READ':
            if self.mode == 'READ_STREAM':
                self.rw = 'R'
                self._emit(ss, es, self.ptr, pdata, 'R')
                self._advance()

        elif ptype == 'STOP':
            if self.rw:
                self._emit_datetime(es, self.rw)
            self.mode = 'IDLE'
            self.time_bytes = {}
            self.seconds_write_ss = None
            self.rw = None
