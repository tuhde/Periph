import sigrokdecode as srd

# SA0 selects 0x20 / 0x21.
ADDRS = {0x20, 0x21}
WHO_AM_I_VALUE = 0xD7

REGS = {
    0x00: 'STATUS', 0x01: 'OUT_X_MSB', 0x02: 'OUT_X_LSB', 0x03: 'OUT_Y_MSB',
    0x04: 'OUT_Y_LSB', 0x05: 'OUT_Z_MSB', 0x06: 'OUT_Z_LSB', 0x07: 'DR_STATUS',
    0x08: 'F_STATUS', 0x09: 'F_SETUP', 0x0A: 'F_EVENT', 0x0B: 'INT_SRC_FLAG',
    0x0C: 'WHO_AM_I', 0x0D: 'CTRL_REG0', 0x0E: 'RT_CFG', 0x0F: 'RT_SRC',
    0x10: 'RT_THS', 0x11: 'RT_COUNT', 0x12: 'TEMP', 0x13: 'CTRL_REG1',
    0x14: 'CTRL_REG2', 0x15: 'CTRL_REG3',
}

DR = {0: '800 Hz', 1: '400 Hz', 2: '200 Hz', 3: '100 Hz', 4: '50 Hz', 5: '25 Hz', 6: '12.5 Hz', 7: '12.5 Hz'}
FS = {0: '±2000 dps', 1: '±1000 dps', 2: '±500 dps', 3: '±250 dps'}
SENS_MDPS = {0: 62.5, 1: 31.25, 2: 15.625, 3: 7.8125}  # mdps/LSB at FS_DOUBLE = 0
BW = {0: 'BW0 (widest)', 1: 'BW1', 2: 'BW2', 3: 'BW3 (narrowest)'}
F_MODE = {0: 'disabled', 1: 'circular', 2: 'stop', 3: 'stop'}
SRC_BITS = {3: 'BOOTEND', 2: 'SRC_FIFO', 1: 'SRC_RT', 0: 'SRC_DRDY'}
DR_STATUS_BITS = {7: 'ZYXOW', 6: 'ZOW', 5: 'YOW', 4: 'XOW', 3: 'ZYXDR', 2: 'ZDR', 1: 'YDR', 0: 'XDR'}
RT_SRC_BITS = {6: 'EA', 5: 'ZRT', 4: 'Z_POL', 3: 'YRT', 2: 'Y_POL', 1: 'XRT', 0: 'X_POL'}

ANN_REG_WRITE = 0
ANN_REG_READ = 1
ANN_PTR_WRITE = 2
ANN_WARNING = 3


def _bracket(names):
    return ('[' + ' '.join(names) + ']') if names else ''


def _flags(raw, names):
    return [n for bit, n in sorted(names.items(), reverse=True) if raw & (1 << bit)]


def _fmt(name, raw, parts):
    return ('%s 0x%02X ' % (name, raw) + ' '.join(p for p in parts if p)).strip()


def _decode_reg(reg, raw, state):
    """Return the decoded text for one register value."""
    if reg in (0x00, 0x07):
        return _fmt(REGS[reg], raw, [_bracket(_flags(raw, DR_STATUS_BITS))])
    if reg == 0x08:
        return _fmt('F_STATUS', raw, ['F_OVF' if raw & 0x80 else '', 'F_WMKF' if raw & 0x40 else '',
                                      'F_CNT=%d' % (raw & 0x3F)])
    if reg == 0x09:
        return _fmt('F_SETUP', raw, ['f_mode=%s' % F_MODE[(raw >> 6) & 3], 'f_wmrk=%d' % (raw & 0x3F)])
    if reg == 0x0A:
        return _fmt('F_EVENT', raw, ['F_EVENT' if raw & 0x20 else '', 'fe_time=%d' % (raw & 0x1F)])
    if reg == 0x0B:
        return _fmt('INT_SRC_FLAG', raw, [_bracket(_flags(raw, SRC_BITS))])
    if reg == 0x0C:
        return 'WHO_AM_I 0x%02X%s' % (raw, ' (FXAS21002C ✓)' if raw == WHO_AM_I_VALUE else ' (expected 0xD7!)')
    if reg == 0x0D:
        return _fmt('CTRL_REG0', raw, ['bw=%s' % BW[raw >> 6], 'SPIW' if raw & 0x20 else '',
                                       'hpf_sel=%d' % ((raw >> 3) & 3), 'HPF_EN' if raw & 4 else 'hpf off',
                                       'fs=%s' % FS[raw & 3]])
    if reg == 0x0E:
        return _fmt('RT_CFG', raw, ['ELE' if raw & 8 else '', _bracket(_flags(raw, {2: 'ZTEFE', 1: 'YTEFE', 0: 'XTEFE'}))])
    if reg == 0x0F:
        return _fmt('RT_SRC', raw, [_bracket(_flags(raw, RT_SRC_BITS))])
    if reg == 0x10:
        ths = raw & 0x7F
        mdps = (ths + 1) * 256 * SENS_MDPS[state.get('fs', 3)] * (2 if state.get('dbl') else 1)
        return _fmt('RT_THS', raw, ['dbcntm=%d' % (raw >> 7), 'ths=%d (%.1f dps)' % (ths, mdps * 1e-3)])
    if reg == 0x11:
        return _fmt('RT_COUNT', raw, ['count=%d' % raw])
    if reg == 0x12:
        v = raw if raw < 0x80 else raw - 0x100
        return 'TEMP 0x%02X (%d °C)' % (raw, v)
    if reg == 0x13:
        return _fmt('CTRL_REG1', raw, ['RST' if raw & 0x40 else '', 'ST' if raw & 0x20 else '',
                                       'dr=%s' % DR[(raw >> 2) & 7],
                                       'ACTIVE' if raw & 2 else ('READY' if raw & 1 else 'STANDBY')])
    if reg == 0x14:
        return _fmt('CTRL_REG2', raw, [_bracket(_flags(raw, {6: 'INT_EN_FIFO', 4: 'INT_EN_RT', 2: 'INT_EN_DRDY'})),
                                       _bracket(_flags(raw, {7: 'INT_CFG_FIFO=INT1', 5: 'INT_CFG_RT=INT1',
                                                             3: 'INT_CFG_DRDY=INT1'})),
                                       'ipol=%s' % ('active-high' if raw & 2 else 'active-low'),
                                       'pp_od=%s' % ('open-drain' if raw & 1 else 'push-pull')])
    if reg == 0x15:
        return _fmt('CTRL_REG3', raw, ['EXTCTRLEN' if raw & 4 else '', 'WRAPTOONE' if raw & 8 else '',
                                       'FS_DOUBLE' if raw & 1 else ''])
    return 'Reg[0x%02X] 0x%02X' % (reg, raw)


def _int16_be(buf, offset):
    """Sign-extend a big-endian 16-bit pair."""
    v = ((buf[offset] & 0xFF) << 8) | (buf[offset + 1] & 0xFF)
    return v if v < 0x8000 else v - 0x10000


def _warn_tag(msg):
    """Short (<= 5 char) tag for a warning message, used as the narrow-zoom tier."""
    m = msg.lower()
    if 'who_am_i' in m or 'identity' in m or 'device id' in m:
        return 'ID?'
    if 'address' in m:
        return 'ADDR?'
    return 'WARN'


def _with_short(strings):
    """Data annotations carry >= 3 tiers (long, medium, short); if a call
    site supplied fewer, derive the missing tier from the existing text."""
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
    id = 'fxas21002c'
    name = 'FXAS21002C'
    longname = 'NXP FXAS21002C 3-axis MEMS gyroscope'
    desc = 'Decode FXAS21002C I2C register transactions.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['fxas21002c']
    tags = ['IC', 'Sensor', 'Gyroscope']

    annotations = (
        ('reg-write', 'Register write'),
        ('reg-read', 'Register read'),
        ('ptr-write', 'Register pointer write'),
        ('warning', 'Warning'),
    )
    annotation_rows = (
        ('data', 'Data', (ANN_REG_WRITE, ANN_REG_READ, ANN_PTR_WRITE)),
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
        ('REG_READ' | 'REG_WRITE', (register, bytes))."""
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
        # Last-seen configuration, used to convert the output registers.
        self.cfg = {'fs': 3, 'dbl': 0}

    def start(self):
        self.out_ann = self.register(srd.OUTPUT_ANN)
        self.out_python = self.register(srd.OUTPUT_PYTHON)

    def _warn(self, ss, es, msg):
        self.put(ss, es, self.out_ann, [ANN_WARNING, [msg, _warn_tag(msg)]])

    def _reg_name(self, reg):
        return REGS.get(reg, 'Reg[0x%02X]' % reg)

    def _annotate_rate(self, buf, offset, label):
        """Convert three big-endian signed 16-bit counts to deg/s and rad/s."""
        import math
        raw = [_int16_be(buf, offset + 2 * i) for i in range(3)]
        sens = SENS_MDPS[self.cfg['fs']] * (2 if self.cfg['dbl'] else 1) * 1e-3
        dps = [v * sens for v in raw]
        rad = [v * math.pi / 180.0 for v in dps]
        text = ('Read %s: x=%+.3f dps, y=%+.3f dps, z=%+.3f dps = %+.4f/%+.4f/%+.4f rad/s (raw %d/%d/%d, FS=%s%s)'
                % (label, dps[0], dps[1], dps[2], rad[0], rad[1], rad[2], raw[0], raw[1], raw[2],
                   FS[self.cfg['fs']], ' x2' if self.cfg['dbl'] else ''))
        return [text, 'R GYR %+.3f %+.3f %+.3f dps' % tuple(dps), 'GYR']

    def _finish_transaction(self):
        if self.state not in ('GET_DATA_WRITE', 'GET_DATA_READ', 'GET_REG_PTR'):
            return
        reg = self.reg_ptr
        name = self._reg_name(reg) if reg is not None else '?'
        if self.is_read:
            if not self.databuf or reg is None:
                return
            n = len(self.databuf)
            if reg == 0x01 and n >= 6:
                self.put(self.ss_block, self.es, self.out_ann,
                         [ANN_REG_READ, self._annotate_rate(self.databuf, 0, 'OUT_X_MSB..OUT_Z_LSB')])
                return
            raw = self.databuf[0]
            decoded = _decode_reg(reg, raw, self.cfg)
            self.put(self.ss_block, self.es, self.out_ann,
                     [ANN_REG_READ, ['Read %s: %s' % (name, decoded), 'R %s 0x%02X' % (name, raw)]])
            if reg == 0x0C and raw != WHO_AM_I_VALUE:
                self._warn(self.ss_block, self.es,
                           'WHO_AM_I: expected 0x%02X, got 0x%02X' % (WHO_AM_I_VALUE, raw))
        else:
            if not self.databuf:
                self.put(self.ss_block, self.es, self.out_ann,
                         [ANN_PTR_WRITE, ['Pointer → %s (0x%02X)' % (name, reg), 'PTR 0x%02X' % reg]])
                return
            raw = self.databuf[0]
            if reg == 0x13 and raw & 0x40:
                self.put(self.ss_block, self.es, self.out_ann,
                         [ANN_REG_WRITE, ['Write CTRL_REG1: software reset (RST, no ACK expected)',
                                          'W RST 0x%02X' % raw, 'RST']])
                return
            decoded = _decode_reg(reg, raw, self.cfg)
            self.put(self.ss_block, self.es, self.out_ann,
                     [ANN_REG_WRITE, ['Write %s: %s' % (name, decoded), 'W %s 0x%02X' % (name, raw)]])
            self._track_write(reg, raw)

    def _track_write(self, reg, raw):
        """Update the cached configuration used for the data conversion."""
        if reg == 0x0D:
            self.cfg['fs'] = raw & 3
        elif reg == 0x15:
            self.cfg['dbl'] = raw & 1

    def decode(self, ss, es, data):
        ptype, pdata = data
        self.ss, self.es = ss, es

        if ptype in ('START', 'START REPEAT'):
            if ptype == 'START REPEAT' and self.state == 'GET_REG_PTR':
                pass  # pointer already set; keep databuf
            else:
                self._finish_transaction()
                self.databuf = []
                self.is_read = False
            self.ss_block = ss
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
