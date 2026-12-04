import sigrokdecode as srd

ADDRS = {0x0C, 0x0D, 0x0E, 0x0F}

# Register map from open-source drivers (unverified; the public datasheet has none).
REGS = {
    0x00: 'WAI',
    0x02: 'STAT1',
    0x03: 'DATAXL',
    0x04: 'DATAXH',
    0x05: 'DATAYL',
    0x06: 'DATAYH',
    0x07: 'DATAZL',
    0x08: 'DATAZH',
    0x09: 'STAT2',
    0x0A: 'CNTL1',
    0x0B: 'CNTL2',
    0x0C: 'STR',
    0x41: 'AVGCNTL',
    0x42: 'PDCNTL',
}

MODES = {
    0x0: 'standby',
    0x1: 'single measurement',
}

WAI_VALUE = 0x10
LSB_PER_UT = 3.3

ANN_REG_WRITE = 0
ANN_REG_READ = 1
ANN_PTR_WRITE = 2
ANN_STATUS = 3
ANN_WARNING = 4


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
    id = 'ist8310'
    name = 'IST8310'
    longname = 'IST8310 3-axis magnetometer'
    desc = 'Decode IST8310 I2C 3-axis magnetometer register transactions.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['ist8310']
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

    def start(self):
        self.out_ann = self.register(srd.OUTPUT_ANN)
        self.out_python = self.register(srd.OUTPUT_PYTHON)

    def _warn(self, ss, es, msg, tag='WARN'):
        self.put(ss, es, self.out_ann, [ANN_WARNING, [msg, tag]])

    def _emit_status(self, text, raw, ss, es):
        self.put(ss, es, self.out_ann, [ANN_STATUS, ['STATUS %s' % text, text, '0x%02X' % raw]])
        self.put(ss, es, self.out_python, ('STATUS', (raw, text)))

    def _data_text(self, buf):
        raw = [_signed16(buf[0], buf[1]), _signed16(buf[2], buf[3]), _signed16(buf[4], buf[5])]
        ut = tuple(v / LSB_PER_UT for v in raw)
        return 'DATA: X=%.1f Y=%.1f Z=%.1f µT (raw %d %d %d)' % (ut + tuple(raw))

    @staticmethod
    def _avg_text(code):
        return '%dx' % (1 << code) if code <= 4 else 'reserved'

    def _decode_read(self, reg, buf, ss, es):
        name = REGS.get(reg, 'Reg[0x%02X]' % reg)
        if reg == 0x00 and len(buf) >= 1:
            ok = 'OK' if buf[0] == WAI_VALUE else 'expected 0x10'
            self.put(ss, es, self.out_ann, [ANN_REG_READ, ['R WAI: 0x%02X (%s)' % (buf[0], ok), 'R WAI 0x%02X' % buf[0]]])
            if buf[0] != WAI_VALUE:
                self._warn(ss, es, 'WAI is 0x%02X, expected 0x10' % buf[0], 'WAI')
        elif reg == 0x02 and len(buf) >= 1:
            drdy, dor = buf[0] & 0x01, (buf[0] >> 1) & 0x01
            text = 'STAT1 0x%02X: DRDY=%d DOR=%d' % (buf[0], drdy, dor)
            self.put(ss, es, self.out_ann, [ANN_REG_READ, ['R ' + text, 'R STAT1 0x%02X' % buf[0]]])
            self._emit_status('DRDY=%d DOR=%d' % (drdy, dor), buf[0], ss, es)
            if dor:
                self._warn(ss, es, 'DOR: data overrun, a sample was overwritten before it was read', 'DOR')
        elif reg == 0x03 and len(buf) >= 6:
            self.put(ss, es, self.out_ann, [ANN_REG_READ, ['R ' + self._data_text(buf), 'R DATA']])
        elif reg == 0x41 and len(buf) >= 1:
            v = buf[0]
            text = 'AVGCNTL 0x%02X: Y=%s XZ=%s' % (v, self._avg_text((v >> 3) & 0x07), self._avg_text(v & 0x07))
            self.put(ss, es, self.out_ann, [ANN_REG_READ, ['R ' + text, 'R AVGCNTL 0x%02X' % v]])
        elif buf:
            self.put(ss, es, self.out_ann,
                     [ANN_REG_READ, ['R %s: %s' % (name, ' '.join('0x%02X' % b for b in buf)), 'R %s' % name]])

    def _decode_write(self, reg, buf, ss, es):
        name = REGS.get(reg, 'Reg[0x%02X]' % reg)
        value = buf[0]
        if reg == 0x0A:
            mode = value & 0x0F
            text = 'CNTL1 0x%02X: MODE=%s' % (value, MODES.get(mode, 'continuous / undocumented'))
            self.put(ss, es, self.out_ann, [ANN_REG_WRITE, ['W ' + text, 'W CNTL1 0x%02X' % value]])
        elif reg == 0x0B:
            text = 'CNTL2 0x%02X: SRST=%d DREN=%d DRP=%d' % (value, value & 1, (value >> 2) & 1, (value >> 3) & 1)
            self.put(ss, es, self.out_ann, [ANN_REG_WRITE, ['W ' + text, 'W CNTL2 0x%02X' % value]])
        elif reg == 0x41:
            text = 'AVGCNTL 0x%02X: Y=%s XZ=%s' % (value, self._avg_text((value >> 3) & 0x07), self._avg_text(value & 0x07))
            self.put(ss, es, self.out_ann, [ANN_REG_WRITE, ['W ' + text, 'W AVGCNTL 0x%02X' % value]])
            if (value >> 3) & 0x07 > 4 or value & 0x07 > 4:
                self._warn(ss, es, 'AVGCNTL 0x%02X: averaging code above 4 (16 samples)' % value, 'AVG')
        elif reg == 0x42:
            text = 'PDCNTL 0x%02X%s' % (value, ' (normal)' if value == 0xC0 else '')
            self.put(ss, es, self.out_ann, [ANN_REG_WRITE, ['W ' + text, 'W PDCNTL 0x%02X' % value]])
        else:
            self.put(ss, es, self.out_ann,
                     [ANN_REG_WRITE, ['W %s 0x%02X' % (name, value), 'W %s' % name]])
            if reg in (0x00, 0x02, 0x09) or 0x03 <= reg <= 0x08:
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
