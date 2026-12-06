import sigrokdecode as srd

ADDRS = (0x68, 0x69)

REG_WHO_AM_I = 0x00
REG_SMPLRT_DIV = 0x15
REG_DLPF_FS = 0x16
REG_INT_CFG = 0x17
REG_INT_STATUS = 0x1A
REG_TEMP_OUT_H = 0x1B
REG_GYRO_XOUT_H = 0x1D
REG_PWR_MGM = 0x3E

REGISTERS = {
    0x00: 'WHO_AM_I', 0x15: 'SMPLRT_DIV', 0x16: 'DLPF_FS', 0x17: 'INT_CFG', 0x1A: 'INT_STATUS',
    0x1B: 'TEMP_OUT_H', 0x1C: 'TEMP_OUT_L', 0x1D: 'GYRO_XOUT_H', 0x1E: 'GYRO_XOUT_L',
    0x1F: 'GYRO_YOUT_H', 0x20: 'GYRO_YOUT_L', 0x21: 'GYRO_ZOUT_H', 0x22: 'GYRO_ZOUT_L',
    0x3E: 'PWR_MGM',
}

DLPF_BW = ('256 Hz / 8 kHz', '188 Hz / 1 kHz', '98 Hz / 1 kHz', '42 Hz / 1 kHz',
           '20 Hz / 1 kHz', '10 Hz / 1 kHz', '5 Hz / 1 kHz', 'reserved')
CLK_SEL = ('internal', 'PLL X gyro', 'PLL Y gyro', 'PLL Z gyro', 'PLL 32.768 kHz',
           'PLL 19.2 MHz', 'reserved', 'reserved')

ANN_DATA = 0
ANN_STATUS = 1
ANN_WARNING = 2


def _signed(value, bits):
    sign = 1 << (bits - 1)
    return (value ^ sign) - sign


def _rate(msb, lsb):
    """Gyro axis: signed 16-bit / 14.375 LSB per deg/s."""
    return _signed((msb << 8) | lsb, 16) / 14.375


def _temp(msb, lsb):
    """Die temperature: 35 + (signed 16-bit + 13200) / 280."""
    return 35.0 + (_signed((msb << 8) | lsb, 16) + 13200) / 280.0


def _sample_rate(dlpf_fs, div):
    return (8000.0 if (dlpf_fs & 7) == 0 else 1000.0) / (div + 1)


def _fields(reg, v):
    """Decode a configuration or status register byte into its fields (None if not decoded)."""
    if reg == REG_DLPF_FS:
        return 'FS_SEL=%d DLPF_CFG=%d (%s)' % ((v >> 3) & 3, v & 7, DLPF_BW[v & 7])
    if reg == REG_INT_CFG:
        return ('ACTL=%s OPEN=%s LATCH=%d ANYRD_2CLEAR=%d ITG_RDY_EN=%d RAW_RDY_EN=%d'
                % ('low' if v & 0x80 else 'high', 'open-drain' if v & 0x40 else 'push-pull',
                   (v >> 5) & 1, (v >> 4) & 1, (v >> 2) & 1, v & 1))
    if reg == REG_INT_STATUS:
        return 'ITG_RDY=%d RAW_DATA_RDY=%d' % ((v >> 2) & 1, v & 1)
    if reg == REG_PWR_MGM:
        return ('H_RESET=%d SLEEP=%d STBY=%s%s%s CLK_SEL=%d (%s)'
                % ((v >> 7) & 1, (v >> 6) & 1, 'X' if v & 0x20 else '-', 'Y' if v & 0x10 else '-',
                   'Z' if v & 0x08 else '-', v & 7, CLK_SEL[v & 7]))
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
    id = 'itg3200'
    name = 'ITG3200'
    longname = 'ITG3200 three-axis gyroscope'
    desc = 'Decode ITG3200 I2C register read/write transactions.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['itg3200']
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
        self.dlpf_fs = 0
        self.div = 0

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

        # Burst over temperature and rates (0x1B-0x22) or rates alone (0x1D-0x22).
        if start in (REG_TEMP_OUT_H, REG_GYRO_XOUT_H) and len(vals) >= 2:
            if rw == 'W':
                self._warn(ss, es, 'Write to read-only data registers', 'RO')
                return
            idx, parts, py = 0, [], []
            if start == REG_TEMP_OUT_H and len(vals) >= 2:
                t = _temp(vals[0], vals[1])
                parts.append('T=%.2f °C' % t)
                py.append(('temperature_c', t))
                idx = 2
            for axis in 'XYZ':
                if idx + 1 < len(vals):
                    r = _rate(vals[idx], vals[idx + 1])
                    parts.append('%s=%.2f °/s' % (axis, r))
                    py.append((axis.lower(), r))
                    idx += 2
            text = ' '.join(parts)
            self.put(ss, es, self.out_ann,
                     [ANN_DATA, ['%s %s' % ('R', text), text, parts[0]]])
            self.put(ss, es, self.out_python, ('DATA', (rw, start, dict(py))))
            return

        value = vals[0]
        if start == REG_SMPLRT_DIV:
            self.div = value
            text = 'SMPLRT_DIV=%d -> %.2f Hz' % (value, _sample_rate(self.dlpf_fs, value))
            self.put(ss, buf[0][1], self.out_ann,
                     [ANN_STATUS, ['%s %s [0x%02X] %s' % (rw, name, value, text),
                                   '%s %s=%d' % (rw, name, value), '%s DIV' % rw]])
            self.put(ss, buf[0][1], self.out_python, ('STATUS', (rw, start, value)))
            return
        if start == REG_WHO_AM_I:
            addr = (value >> 1) & 0x3F
            self.put(ss, buf[0][1], self.out_ann,
                     [ANN_DATA, ['%s WHO_AM_I [0x%02X] address bits 6:1 = 0x%02X' % (rw, value, addr),
                                 '%s WHO_AM_I 0x%02X' % (rw, value), 'WHO']])
            self.put(ss, buf[0][1], self.out_python, ('DATA', (rw, start, value)))
            if rw == 'R' and (value & 0x7E) != 0x68:
                self._warn(ss, buf[0][1], 'WHO_AM_I 0x%02X: bits 6:1 should be 110100' % value, 'ID?')
            if rw == 'W':
                self._warn(ss, buf[0][1], 'WHO_AM_I write changes the I2C address', 'ADDR!')
            return
        fields = _fields(start, value)
        if fields is not None:
            if start == REG_DLPF_FS:
                self.dlpf_fs = value
                if rw == 'W' and ((value >> 3) & 3) != 3:
                    self._warn(ss, buf[0][1], 'FS_SEL must be 3 (+-2000 deg/s)', 'FS!')
            self.put(ss, buf[0][1], self.out_ann,
                     [ANN_STATUS, ['%s %s [0x%02X] %s' % (rw, name, value, fields),
                                   '%s %s 0x%02X' % (rw, name, value), '%s %s' % (rw, name[:4])]])
            self.put(ss, buf[0][1], self.out_python, ('STATUS', (rw, start, value)))
            return
        self.put(ss, es, self.out_ann,
                 [ANN_DATA, ['%s %s [%s]' % (rw, name, ' '.join('0x%02X' % b for b in vals)),
                             '%s %s' % (rw, name), name[:6]]])
        self.put(ss, es, self.out_python, ('DATA', (rw, start, bytes(vals))))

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
