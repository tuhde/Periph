import sigrokdecode as srd

ADDRS = {0x68}

REGISTERS = {
    0x00: 'SECONDS',  0x01: 'MINUTES',  0x02: 'CENT_HOURS',
    0x03: 'DAY',      0x04: 'DATE',     0x05: 'MONTH',
    0x06: 'YEARS',    0x07: 'CAL_CFG1', 0x08: 'TCH2',
    0x09: 'CFG2',     0x20: 'SF_KEY1',  0x21: 'SF_KEY2',
    0x22: 'SFR',
}
STATUS_REGS = {0x07, 0x08, 0x09, 0x20, 0x21, 0x22}
TIME_REGS = range(0x00, 0x07)

SF_KEY1 = 0x5E
SF_KEY2 = 0xC7

WEEKDAY_NAMES = ('Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat')

# (mask, low, high) for the BCD validity check of each time register.
BCD_LIMITS = {
    0x00: (0x7F, 0, 59), 0x01: (0x7F, 0, 59), 0x02: (0x3F, 0, 23),
    0x04: (0x3F, 1, 31), 0x05: (0x1F, 1, 12), 0x06: (0xFF, 0, 99),
}

ANN_DATA     = 0
ANN_STATUS   = 1
ANN_DATETIME = 2
ANN_WARNING  = 3


def _bcd(byte):
    return (byte >> 4) * 10 + (byte & 0x0F)


def _bcd_valid(reg, byte):
    if reg == 0x03:
        return 1 <= (byte & 0x07) <= 7
    mask, low, high = BCD_LIMITS[reg]
    value = byte & mask
    if (value & 0x0F) > 9 or (value >> 4) > 9:
        return False
    return low <= _bcd(value) <= high


def _calibration_ppm(byte):
    cal = byte & 0x1F
    if byte & 0x20:
        return -cal * 1e6 / 245760.0
    return cal * 1e6 / 491520.0


def _decode_value(reg, byte):
    """Register-specific decode text for the time registers (data row)."""
    if reg == 0x00:
        return 'Seconds=%02d STOP=%d' % (_bcd(byte & 0x7F), (byte >> 7) & 1)
    if reg == 0x01:
        return 'Minutes=%02d OF=%d' % (_bcd(byte & 0x7F), (byte >> 7) & 1)
    if reg == 0x02:
        return 'Hours=%02d (24h) CENT_EN=%d CENT=%d' % (_bcd(byte & 0x3F), (byte >> 7) & 1, (byte >> 6) & 1)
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


def _decode_status(reg, byte):
    """Decode text for the configuration / special-function registers (status row)."""
    if reg == 0x07:
        ft = (byte >> 6) & 1
        return ('OUT=%d FT=%d S=%d CAL=%d (%+.2f ppm)%s'
                % ((byte >> 7) & 1, ft, (byte >> 5) & 1, byte & 0x1F, _calibration_ppm(byte),
                   ' IRQ=test clock' if ft else ' IRQ=OUT level'))
    if reg == 0x08:
        return 'TCH2=%d (switch 2 %s)' % ((byte >> 5) & 1, 'closed' if byte & 0x20 else 'open')
    if reg == 0x09:
        tche = byte & 0x0F
        return ('TCFE=%d TCHE=0x%X (charger %s)'
                % ((byte >> 6) & 1, tche, 'active' if tche == 0x5 else 'inactive'))
    if reg == 0x20:
        return 'SF KEY 1 = 0x%02X%s' % (byte, '' if byte == SF_KEY1 else ' (wrong key, expected 0x5E)')
    if reg == 0x21:
        return 'SF KEY 2 = 0x%02X%s' % (byte, '' if byte == SF_KEY2 else ' (wrong key, expected 0xC7)')
    if reg == 0x22:
        return 'FTF=%d (calibration output %s)' % (byte & 1, '1 Hz' if byte & 1 else '512 Hz')
    return '0x%02X' % byte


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
    id = 'bq32000'
    name = 'BQ32000'
    longname = 'TI BQ32000 real-time clock with trickle charger'
    desc = 'Decode BQ32000 I2C register read/write transactions.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['bq32000']
    tags = ['IC', 'Clock/timing']

    annotations = (
        ('data',     'Register data'),
        ('status',   'Configuration register'),
        ('datetime', 'Decoded date/time'),
        ('warning',  'Warning'),
    )
    annotation_rows = (
        ('data',     'Data',      (ANN_DATA,)),
        ('status',   'Status',    (ANN_STATUS,)),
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
        self.key_state = 0       # 0 = no key, 1 = KEY1 written, 2 = both keys written (SFR armed)

    def start(self):
        self.out_ann = self.register(srd.OUTPUT_ANN)
        self.out_python = self.register(srd.OUTPUT_PYTHON)

    def _warn(self, ss, es, msg, code):
        self.put(ss, es, self.out_ann, [ANN_WARNING, [msg, code]])

    def _track_keys(self, ss, es, reg, byte):
        """Special-function key sequence: KEY1 = 0x5E, then KEY2 = 0xC7, then the SFR write.
        Any other write in between breaks the sequence."""
        if reg == 0x20:
            self.key_state = 1 if byte == SF_KEY1 else 0
        elif reg == 0x21:
            self.key_state = 2 if (self.key_state == 1 and byte == SF_KEY2) else 0
        elif reg == 0x22:
            if self.key_state != 2:
                self._warn(ss, es, 'SFR write without the preceding key writes (0x5E to 0x20, 0xC7 to 0x21) '
                           '- ignored by the chip', 'NOKEY')
            self.key_state = 0
        else:
            self.key_state = 0

    def _emit(self, ss, es, reg, byte, rw):
        if reg not in REGISTERS:
            self._warn(ss, es, '%s of reserved register 0x%02X' % ('Write' if rw == 'W' else 'Read', reg),
                       'RSVD')
            if rw == 'W':
                self.key_state = 0
            return
        name = REGISTERS[reg]
        if rw == 'W':
            self._track_keys(ss, es, reg, byte)
        if reg in TIME_REGS:
            self.time_bytes[reg] = byte
            if not _bcd_valid(reg, byte):
                self._warn(ss, es, 'Invalid BCD value 0x%02X in %s' % (byte, name), 'BCD')
            text = _decode_value(reg, byte)
            self.put(ss, es, self.out_ann,
                     [ANN_DATA, ['%s %s [0x%02X] %s' % (rw, name, reg, text),
                                 '%s %s 0x%02X' % (rw, name, byte),
                                 '%s 0x%02X' % (rw, reg)]])
            self.put(ss, es, self.out_python, ('DATA', (rw, reg, byte)))
            return
        text = _decode_status(reg, byte)
        self.put(ss, es, self.out_ann,
                 [ANN_STATUS, ['%s %s [0x%02X] %s' % (rw, name, reg, text),
                               '%s %s 0x%02X' % (rw, name, byte),
                               '%s 0x%02X' % (rw, byte)]])
        self.put(ss, es, self.out_python, ('STATUS', (rw, reg, byte)))

    def _emit_datetime(self, es, rw):
        """After a transaction that covered all seven time registers, annotate the combined
        YYYY-MM-DD hh:mm:ss value over the whole transaction."""
        t = self.time_bytes
        if self.txn_ss is None or any(r not in t for r in TIME_REGS):
            return
        text = '20%02d-%02d-%02d %02d:%02d:%02d' % (
            _bcd(t[0x06]), _bcd(t[0x05] & 0x1F), _bcd(t[0x04] & 0x3F),
            _bcd(t[0x02] & 0x3F), _bcd(t[0x01] & 0x7F), _bcd(t[0x00] & 0x7F))
        flags = []
        if t[0x00] & 0x80:
            flags.append('STOP')
        if t[0x01] & 0x80:
            flags.append('OF')
        suffix = (' [%s]' % ' '.join(flags)) if flags else ''
        self.put(self.txn_ss, es, self.out_ann,
                 [ANN_DATETIME, ['%s %s%s' % ('Set' if rw == 'W' else 'Read', text, suffix), text, text[11:]]])
        self.put(self.txn_ss, es, self.out_python, ('DATETIME', (rw, text)))

    def decode(self, ss, es, data):
        ptype, pdata = data

        if ptype == 'START':
            self.mode = 'IDLE'
            self.txn_ss = ss
            self.time_bytes = {}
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
                self.ptr = pdata
                self.saved_ptr = pdata
                self.mode = 'WRITE_STREAM'
                self.put(ss, es, self.out_ann,
                         [ANN_DATA, ['Pointer → %s (0x%02X)' % (REGISTERS.get(pdata, 'reserved'), pdata),
                                     'PTR 0x%02X' % pdata,
                                     'P%02X' % pdata]])
                if pdata not in REGISTERS:
                    self._warn(ss, es, 'Pointer set to reserved register 0x%02X' % pdata, 'RSVD')
            elif self.mode == 'WRITE_STREAM':
                self.rw = 'W'
                self._emit(ss, es, self.ptr, pdata, 'W')
                self.ptr = (self.ptr + 1) & 0xFF
                self.saved_ptr = self.ptr

        elif ptype == 'DATA READ':
            if self.mode == 'READ_STREAM':
                self.rw = 'R'
                self._emit(ss, es, self.ptr, pdata, 'R')
                self.ptr = (self.ptr + 1) & 0xFF
                self.saved_ptr = self.ptr

        elif ptype == 'STOP':
            if self.rw:
                self._emit_datetime(es, self.rw)
            self.mode = 'IDLE'
            self.time_bytes = {}
            self.rw = None
