import sigrokdecode as srd

ADDRS = {0x0E, 0x0F}

REGS = {
    0x00: 'DR_STATUS',
    0x01: 'OUT_X_MSB',
    0x02: 'OUT_X_LSB',
    0x03: 'OUT_Y_MSB',
    0x04: 'OUT_Y_LSB',
    0x05: 'OUT_Z_MSB',
    0x06: 'OUT_Z_LSB',
    0x07: 'WHO_AM_I',
    0x08: 'SYSMOD',
    0x09: 'OFF_X_MSB',
    0x0A: 'OFF_X_LSB',
    0x0B: 'OFF_Y_MSB',
    0x0C: 'OFF_Y_LSB',
    0x0D: 'OFF_Z_MSB',
    0x0E: 'OFF_Z_LSB',
    0x0F: 'DIE_TEMP',
    0x10: 'CTRL_REG1',
    0x11: 'CTRL_REG2',
}

READ_ONLY = set(range(0x00, 0x09)) | {0x0F}

SYSMODS = {0: 'STANDBY', 1: 'ACTIVE RAW', 2: 'ACTIVE', 3: 'reserved'}
OSR = (16, 32, 64, 128)

WHO_AM_I_VALUE = 0xC4
UT_PER_COUNT = 0.1

ANN_REG_WRITE = 0
ANN_REG_READ = 1
ANN_PTR_WRITE = 2
ANN_STATUS = 3
ANN_WARNING = 4


def _signed16(hi, lo):
    v = (hi << 8) | lo
    return v - 0x10000 if v & 0x8000 else v


def _signed8(v):
    return v - 0x100 if v & 0x80 else v


def _ctrl1_text(v):
    dr, os_ = v >> 5, (v >> 3) & 0x03
    return 'ODR=%g Hz OSR=%d FR=%d TM=%d AC=%d' % (
        80.0 / (1 << (dr + os_)), OSR[os_], (v >> 2) & 1, (v >> 1) & 1, v & 1)


def _ctrl2_text(v):
    return 'AUTO_MRST_EN=%d RAW=%d Mag_RST=%d' % ((v >> 7) & 1, (v >> 5) & 1, (v >> 4) & 1)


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
    id = 'mag3110'
    name = 'MAG3110'
    longname = 'MAG3110 3-axis magnetometer'
    desc = 'Decode MAG3110 I2C 3-axis magnetometer register transactions.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['mag3110']
    tags = ['IC', 'Sensor', 'Magnetometer']

    annotations = (
        ('reg-write', 'Register write'),
        ('reg-read', 'Register read'),
        ('ptr-write', 'Register pointer write'),
        ('status', 'Status flags'),
        ('warning', 'Warning'),
    )
    annotation_rows = (
        ('data', 'Data', (ANN_REG_WRITE, ANN_REG_READ, ANN_PTR_WRITE)),
        ('status', 'Status', (ANN_STATUS,)),
        ('warnings', 'Warnings', (ANN_WARNING,)),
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
        self.state = 'IDLE'
        self.addr = None
        self.is_read = False
        self.reg_ptr = None
        self.databuf = []
        self.ss_block = None
        self.ss = None
        self.es = None
        self.ctrl1 = None      # last CTRL_REG1 value seen (read or written)
        self.active = False    # from SYSMOD reads and CTRL_REG1.AC

    def start(self):
        self.out_ann = self.register(srd.OUTPUT_ANN)
        self.out_python = self.register(srd.OUTPUT_PYTHON)

    def _warn(self, ss, es, msg, tag='WARN'):
        self.put(ss, es, self.out_ann, [ANN_WARNING, [msg, tag]])

    def _emit_status(self, text, raw, ss, es):
        self.put(ss, es, self.out_ann, [ANN_STATUS, ['STATUS %s' % text, text, '0x%02X' % raw]])
        self.put(ss, es, self.out_python, ('STATUS', (raw, text)))

    def _read(self, ss, es, long_text, short_text):
        self.put(ss, es, self.out_ann, [ANN_REG_READ, ['R ' + long_text, 'R ' + short_text]])

    def _fast(self):
        return self.ctrl1 is not None and (self.ctrl1 >> 2) & 1 == 1

    def _decode_data(self, buf, ss, es):
        if self._fast() and len(buf) < 6:
            raw = [_signed8(b) * 256 for b in buf[:3]]
            tag = ' (FR, MSB only)'
        else:
            raw = [_signed16(buf[2 * i], buf[2 * i + 1]) for i in range(len(buf) // 2)][:3]
            tag = ''
        if len(raw) < 3:
            self._read(ss, es, 'OUT burst: ' + ' '.join('0x%02X' % b for b in buf), 'OUT')
            return
        ut = tuple(v * UT_PER_COUNT for v in raw)
        self._read(ss, es, 'DATA: X=%.1f Y=%.1f Z=%.1f µT (raw %d %d %d)%s' % (ut + tuple(raw) + (tag,)), 'DATA')

    def _decode_read(self, reg, buf, ss, es):
        name = REGS.get(reg, 'Reg[0x%02X]' % reg)
        v = buf[0]
        if reg == 0x00:
            flags = ' '.join('%s=%d' % (n, (v >> b) & 1) for n, b in
                             (('ZYXOW', 7), ('ZOW', 6), ('YOW', 5), ('XOW', 4),
                              ('ZYXDR', 3), ('ZDR', 2), ('YDR', 1), ('XDR', 0)))
            self._read(ss, es, 'DR_STATUS 0x%02X: %s' % (v, flags), 'DR_STATUS 0x%02X' % v)
            self._emit_status('ZYXDR=%d ZYXOW=%d' % ((v >> 3) & 1, (v >> 7) & 1), v, ss, es)
            if len(buf) >= 7:
                self._decode_data(buf[1:7], ss, es)
            elif len(buf) >= 4 and self._fast():
                self._decode_data(buf[1:4], ss, es)
        elif reg == 0x01:
            self._decode_data(buf, ss, es)
        elif 0x02 <= reg <= 0x06:
            self._read(ss, es, '%s: %s' % (name, ' '.join('0x%02X' % b for b in buf)), name)
            self._warn(ss, es, 'data burst starts at %s, not OUT_X_MSB (0x01)' % name, 'BURST')
        elif reg == 0x07:
            ok = 'OK' if v == WHO_AM_I_VALUE else 'expected 0xC4'
            self._read(ss, es, 'WHO_AM_I: 0x%02X (%s)' % (v, ok), 'WHO_AM_I 0x%02X' % v)
            if v != WHO_AM_I_VALUE:
                self._warn(ss, es, 'WHO_AM_I is 0x%02X, expected 0xC4' % v, 'ID')
        elif reg == 0x08:
            mode = SYSMODS[v & 0x03]
            self.active = (v & 0x03) != 0
            self._read(ss, es, 'SYSMOD 0x%02X: %s' % (v, mode), 'SYSMOD %s' % mode)
        elif 0x09 <= reg <= 0x0E and reg % 2 == 1 and len(buf) >= 2:
            n = min(len(buf) // 2, (0x0F - reg) // 2)
            offs = [_signed16(buf[2 * i], buf[2 * i + 1]) >> 1 for i in range(n)]
            axes = 'XYZ'[(reg - 0x09) // 2:]
            text = ' '.join('%s=%d' % (axes[i], offs[i]) for i in range(n))
            self._read(ss, es, 'OFFSETS: %s counts' % text, 'OFFSETS')
        elif reg == 0x0F:
            self._read(ss, es, 'DIE_TEMP: %d °C' % _signed8(v), 'DIE_TEMP')
        elif reg == 0x10:
            self.ctrl1 = v
            self.active = bool(v & 0x01)
            self._read(ss, es, 'CTRL_REG1 0x%02X: %s' % (v, _ctrl1_text(v)), 'CTRL_REG1 0x%02X' % v)
            if len(buf) >= 2:
                self._read(ss, es, 'CTRL_REG2 0x%02X: %s' % (buf[1], _ctrl2_text(buf[1])), 'CTRL_REG2 0x%02X' % buf[1])
        elif reg == 0x11:
            self._read(ss, es, 'CTRL_REG2 0x%02X: %s' % (v, _ctrl2_text(v)), 'CTRL_REG2 0x%02X' % v)
        else:
            self._read(ss, es, '%s: %s' % (name, ' '.join('0x%02X' % b for b in buf)), name)

    def _decode_write(self, reg, buf, ss, es):
        name = REGS.get(reg, 'Reg[0x%02X]' % reg)
        value = buf[0]
        if reg == 0x10:
            self.put(ss, es, self.out_ann,
                     [ANN_REG_WRITE, ['W CTRL_REG1 0x%02X: %s' % (value, _ctrl1_text(value)), 'W CTRL_REG1 0x%02X' % value]])
            if self.active and (self.ctrl1 is None or (value & 0xFE) != (self.ctrl1 & 0xFE)):
                self._warn(ss, es, 'CTRL_REG1 changed beyond AC while ACTIVE (enter STANDBY first)', 'ACTIVE')
            self.ctrl1 = value
            self.active = bool(value & 0x01)
        elif reg == 0x11:
            self.put(ss, es, self.out_ann,
                     [ANN_REG_WRITE, ['W CTRL_REG2 0x%02X: %s' % (value, _ctrl2_text(value)), 'W CTRL_REG2 0x%02X' % value]])
            if not value & 0x80:
                self._warn(ss, es, 'CTRL_REG2 written without AUTO_MRST_EN', 'MRST')
        elif 0x09 <= reg <= 0x0E and reg % 2 == 1 and len(buf) >= 2:
            n = min(len(buf) // 2, (0x0F - reg) // 2)
            offs = [_signed16(buf[2 * i], buf[2 * i + 1]) >> 1 for i in range(n)]
            axes = 'XYZ'[(reg - 0x09) // 2:]
            text = ' '.join('%s=%d' % (axes[i], offs[i]) for i in range(n))
            self.put(ss, es, self.out_ann, [ANN_REG_WRITE, ['W OFFSETS: %s counts' % text, 'W OFFSETS']])
        else:
            self.put(ss, es, self.out_ann,
                     [ANN_REG_WRITE, ['W %s 0x%02X' % (name, value), 'W %s' % name]])
            if reg in READ_ONLY:
                self._warn(ss, es, 'write to read-only register %s' % name, 'RO')

    def _finish_transaction(self):
        if self.state not in ('GET_DATA_WRITE', 'GET_DATA_READ', 'GET_REG_PTR'):
            return
        reg = self.reg_ptr
        if reg is None:
            if self.databuf:
                self._warn(self.ss_block, self.es, 'Read %d byte(s) with no register pointer set' % len(self.databuf))
            return
        name = REGS.get(reg, 'Reg[0x%02X]' % reg)
        if self.is_read:
            if self.databuf:
                self._decode_read(reg, self.databuf, self.ss_block, self.es)
        elif not self.databuf:
            self.put(self.ss_block, self.es, self.out_ann,
                     [ANN_PTR_WRITE, ['Pointer → %s (0x%02X)' % (name, reg), 'PTR 0x%02X' % reg]])
        else:
            self._decode_write(reg, self.databuf, self.ss_block, self.es)

    def decode(self, ss, es, data):
        self.ss, self.es = ss, es
        ptype, pdata = data

        if ptype in ('START', 'START REPEAT'):
            if ptype == 'START REPEAT' and self.state == 'GET_REG_PTR':
                pass  # pointer-only write followed by repeated start; keep reg_ptr
            else:
                self._finish_transaction()
                self.databuf = []
                self.is_read = False
            self.ss_block = self.ss
            self.state = 'GET_ADDR'

        elif ptype in ('ADDRESS READ', 'ADDRESS WRITE'):
            addr = pdata
            if addr not in ADDRS:
                self.state = 'IDLE'
                return
            self.addr = addr
            self.is_read = (ptype == 'ADDRESS READ')
            if self.is_read:
                self.databuf = []
                self.state = 'GET_DATA_READ'
            else:
                self.state = 'GET_REG_PTR'

        elif ptype == 'DATA WRITE':
            byte = pdata
            if self.state == 'GET_REG_PTR':
                self.reg_ptr = byte
                self.databuf = []
                self.state = 'GET_DATA_WRITE'
            elif self.state == 'GET_DATA_WRITE':
                self.databuf.append(byte)

        elif ptype == 'DATA READ':
            if self.state == 'GET_DATA_READ':
                self.databuf.append(pdata)

        elif ptype == 'STOP':
            self._finish_transaction()
            self.state = 'IDLE'
            self.databuf = []
