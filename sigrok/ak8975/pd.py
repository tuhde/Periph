import sigrokdecode as srd

ADDRS = {0x0C, 0x0D, 0x0E, 0x0F}

REGS = {
    0x00: 'WIA',
    0x01: 'INFO',
    0x02: 'ST1',
    0x03: 'HXL',
    0x04: 'HXH',
    0x05: 'HYL',
    0x06: 'HYH',
    0x07: 'HZL',
    0x08: 'HZH',
    0x09: 'ST2',
    0x0A: 'CNTL',
    0x0B: 'RSV',
    0x0C: 'ASTC',
    0x0D: 'TS1',
    0x0E: 'TS2',
    0x0F: 'I2CDIS',
    0x10: 'ASAX',
    0x11: 'ASAY',
    0x12: 'ASAZ',
}

MODES = {
    0x0: 'power-down',
    0x1: 'single measurement',
    0x8: 'self-test',
    0xF: 'fuse-ROM access',
}

UT_PER_COUNT = 0.3

ANN_REG_WRITE = 0
ANN_REG_READ = 1
ANN_PTR_WRITE = 2
ANN_STATUS = 3
ANN_CONV_START = 4
ANN_CONV_DONE = 5
ANN_WARNING = 6


def _signed16(lo, hi):
    v = (hi << 8) | lo
    return v - 0x10000 if v & 0x8000 else v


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
    id = 'ak8975'
    name = 'AK8975'
    longname = 'AK8975 3-axis magnetometer'
    desc = 'Decode AK8975 I2C 3-axis magnetometer register transactions.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['ak8975']
    tags = ['IC', 'Sensor', 'Magnetometer']

    annotations = (
        ('reg-write', 'Register write'),
        ('reg-read', 'Register read'),
        ('ptr-write', 'Register pointer write'),
        ('status', 'Status flags'),
        # Named start/end pair for the conversion conformance check (see the
        # Timing Constraints and Sigrok Decoder sections of the chip spec and
        # specs/magnetometer/ak8975_timing.conf).
        ('conversion-start', 'Conversion start'),
        ('conversion-done', 'Conversion done'),
        ('warning', 'Warning'),
    )
    annotation_rows = (
        ('data', 'Data', (ANN_REG_WRITE, ANN_REG_READ, ANN_PTR_WRITE)),
        ('status', 'Status', (ANN_STATUS,)),
        ('timing', 'Timing', (ANN_CONV_START, ANN_CONV_DONE)),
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
        self.asa = None          # (ASAX, ASAY, ASAZ) once seen
        self.conv_pending = False  # a CNTL write of mode 0001 awaits its ST1 read with DRDY = 1

    def start(self):
        self.out_ann = self.register(srd.OUTPUT_ANN)
        self.out_python = self.register(srd.OUTPUT_PYTHON)

    def _warn(self, ss, es, msg, tag='WARN'):
        self.put(ss, es, self.out_ann, [ANN_WARNING, [msg, tag]])

    def _emit_status(self, text, raw, ss, es):
        self.put(ss, es, self.out_ann, [ANN_STATUS, ['STATUS %s' % text, text, '0x%02X' % raw]])
        self.put(ss, es, self.out_python, ('STATUS', (raw, text)))

    def _adjusted(self, raw, axis):
        if self.asa is None:
            return None
        return raw * ((self.asa[axis] - 128) * 0.5 / 128.0 + 1.0) * UT_PER_COUNT

    def _data_text(self, buf):
        raw = [_signed16(buf[0], buf[1]), _signed16(buf[2], buf[3]), _signed16(buf[4], buf[5])]
        text = 'DATA: raw X=%d Y=%d Z=%d' % tuple(raw)
        adj = [self._adjusted(raw[i], i) for i in range(3)]
        if adj[0] is not None:
            text += ' (X=%.1f, Y=%.1f, Z=%.1f µT)' % tuple(adj)
        return text

    def _decode_read(self, reg, buf, ss, es):
        name = REGS.get(reg, 'Reg[0x%02X]' % reg)
        if reg == 0x00 and len(buf) >= 1:
            ok = 'OK' if buf[0] == 0x48 else 'expected 0x48'
            self.put(ss, es, self.out_ann, [ANN_REG_READ, ['R WIA: 0x%02X (%s)' % (buf[0], ok), 'R WIA 0x%02X' % buf[0]]])
            if buf[0] != 0x48:
                self._warn(ss, es, 'WIA is 0x%02X, expected 0x48' % buf[0], 'WIA')
        elif reg == 0x02 and len(buf) >= 1:
            drdy = buf[0] & 0x01
            text = 'ST1 0x%02X: DRDY=%d' % (buf[0], drdy)
            self.put(ss, es, self.out_ann, [ANN_REG_READ, ['R ' + text, 'R ST1 0x%02X' % buf[0]]])
            self._emit_status('DRDY=%d' % drdy, buf[0], ss, es)
            if drdy and self.conv_pending:
                self.put(ss, es, self.out_ann,
                         [ANN_CONV_DONE, ['conversion_done: first ST1 read with DRDY = 1', 'conversion_done', 'CONV✓']])
                self.conv_pending = False
        elif reg == 0x03 and len(buf) in (6, 7):
            text = self._data_text(buf)
            if len(buf) == 7:
                st2 = buf[6]
                text += ', ST2 0x%02X HOFL=%d DERR=%d' % (st2, (st2 >> 3) & 1, (st2 >> 2) & 1)
                self._emit_status('HOFL=%d DERR=%d' % ((st2 >> 3) & 1, (st2 >> 2) & 1), st2, ss, es)
                if st2 & 0x08:
                    self._warn(ss, es, 'HOFL: magnetic sensor overflow, sample invalid', 'HOFL')
                if st2 & 0x04:
                    self._warn(ss, es, 'DERR: data read error, sample invalid', 'DERR')
            self.put(ss, es, self.out_ann, [ANN_REG_READ, ['R ' + text, 'R DATA']])
        elif reg == 0x09 and len(buf) >= 1:
            st2 = buf[0]
            text = 'ST2 0x%02X: HOFL=%d DERR=%d' % (st2, (st2 >> 3) & 1, (st2 >> 2) & 1)
            self.put(ss, es, self.out_ann, [ANN_REG_READ, ['R ' + text, 'R ST2 0x%02X' % st2]])
            self._emit_status('HOFL=%d DERR=%d' % ((st2 >> 3) & 1, (st2 >> 2) & 1), st2, ss, es)
            if st2 & 0x08:
                self._warn(ss, es, 'HOFL: magnetic sensor overflow, sample invalid', 'HOFL')
            if st2 & 0x04:
                self._warn(ss, es, 'DERR: data read error, sample invalid', 'DERR')
        elif reg == 0x10 and len(buf) >= 3:
            self.asa = (buf[0], buf[1], buf[2])
            self.put(ss, es, self.out_ann,
                     [ANN_REG_READ, ['R ASA: X=%d Y=%d Z=%d' % self.asa, 'R ASA %d %d %d' % self.asa]])
        elif buf:
            self.put(ss, es, self.out_ann,
                     [ANN_REG_READ, ['R %s: %s' % (name, ' '.join('0x%02X' % b for b in buf)), 'R %s' % name]])

    def _decode_write(self, reg, buf, ss, es):
        name = REGS.get(reg, 'Reg[0x%02X]' % reg)
        value = buf[0]
        if reg == 0x0A:
            mode = value & 0x0F
            text = 'CNTL 0x%02X: MODE=%s' % (value, MODES.get(mode, 'prohibited'))
            self.put(ss, es, self.out_ann, [ANN_REG_WRITE, ['W ' + text, 'W CNTL 0x%02X' % value]])
            if mode not in MODES or value & 0xF0:
                self._warn(ss, es, 'CNTL 0x%02X: prohibited mode' % value, 'MODE')
            if mode == 0x1:
                self.put(ss, es, self.out_ann,
                         [ANN_CONV_START, ['conversion_start: CNTL write of mode 0001', 'conversion_start', '→CONV']])
                self.conv_pending = True
            else:
                self.conv_pending = False
        elif reg == 0x0C:
            text = 'ASTC 0x%02X: SELF=%d' % (value, (value >> 6) & 1)
            self.put(ss, es, self.out_ann, [ANN_REG_WRITE, ['W ' + text, 'W ASTC 0x%02X' % value]])
            if value & ~0x40 & 0xFF:
                self._warn(ss, es, 'ASTC: only the SELF bit may be set', 'ASTC')
        elif reg == 0x0F:
            self.put(ss, es, self.out_ann,
                     [ANN_REG_WRITE, ['W I2CDIS 0x%02X' % value, 'W I2CDIS 0x%02X' % value]])
            if value == 0x1B:
                self._warn(ss, es, 'I2CDIS = 0x1B: the I2C interface is disabled until power cycle', 'I2CDIS')
        else:
            self.put(ss, es, self.out_ann,
                     [ANN_REG_WRITE, ['W %s 0x%02X' % (name, value), 'W %s' % name]])
            if reg in (0x0B, 0x0D, 0x0E):
                self._warn(ss, es, 'write to reserved/test register %s' % name, 'RSV')
            elif reg in (0x00, 0x01, 0x02) or 0x03 <= reg <= 0x09 or 0x10 <= reg <= 0x12:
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
