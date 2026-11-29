import sigrokdecode as srd

ADDR = 0x51

REGISTERS = {
    0x00: 'ALS_CONF',
    0x01: 'ALS_THDH',
    0x02: 'ALS_THDL',
    0x03: 'PS_CONF1/2',
    0x04: 'PS_CONF3/MS',
    0x05: 'PS_CANC',
    0x06: 'PS_THDL',
    0x07: 'PS_THDH',
    0x08: 'PS_DATA',
    0x09: 'ALS_DATA',
    0x0A: 'WHITE_DATA',
    0x0D: 'INT_FLAG',
    0x0E: 'ID',
}
READ_ONLY = (0x08, 0x09, 0x0A, 0x0D, 0x0E)

# Reserved bits per writable word (low byte | high byte << 8). The high byte
# of ALS_CONF is checked separately: it must stay 0x01.
RESERVED = {
    0x00: 0x0010,   # ALS_CONF bit 4
    0x03: 0xF400,   # PS_CONF2 bits 7:4 and 2
    0x04: 0xC080,   # PS_CONF3 bit 7, PS_MS bits 7:6
}

ALS_IT_MS = (50, 100, 200, 400)
ALS_SENS = (0.024, 0.012, 0.006, 0.003)
ALS_PERS = (1, 2, 4, 8)
PS_DUTY = (160, 320, 640, 1280)
PS_IT = ('1T', '1.5T', '2T', '4T', '8T', '9T', 'reserved', 'reserved')
PS_INT = ('off', 'close', 'away', 'close+away')
PS_MPS = (1, 2, 4, 8)
LED_MA = (50, 75, 100, 120, 140, 160, 180, 200)
FLAGS = ((7, 'PS_UPFLAG'), (6, 'PS_SPFLAG'), (5, 'ALS_IF_L'), (4, 'ALS_IF_H'), (1, 'PS_IF_CLOSE'), (0, 'PS_IF_AWAY'))

ANN_DATA = 0
ANN_WARNING = 1


def _with_short(strings):
    """Data annotations carry >= 3 tiers (long, medium, short); if a call site
    supplied fewer, derive the missing tier from the existing text so a narrow
    PulseView zoom still has something to show."""
    strings = list(strings)
    while 0 < len(strings) < 3:
        strings.append(strings[-1].split()[0][:8])
    return strings


def _als_conf(w):
    text = 'ALS_IT=%d ms ALS_PERS=%d' % (ALS_IT_MS[(w >> 6) & 3], ALS_PERS[(w >> 2) & 3])
    text += ' ALS_INT_SWITCH=%s' % ('white' if w & 0x20 else 'ALS')
    if w & 0x02:
        text += ' ALS_INT_EN'
    return text + (' ALS_SD (off)' if w & 0x01 else ' ALS on')


def _ps_conf12(w):
    text = 'PS_DUTY=1/%d PS_PERS=%d PS_IT=%s' % (PS_DUTY[(w >> 6) & 3], ((w >> 4) & 3) + 1, PS_IT[(w >> 1) & 7])
    text += ' PS_SD (off)' if w & 0x01 else ' PS on'
    text += ' PS_HD=%d bit PS_INT=%s' % (16 if w & 0x0800 else 12, PS_INT[(w >> 8) & 3])
    return text


def _ps_conf3_ms(w):
    parts = ['PS_MPS=%d' % PS_MPS[(w >> 5) & 3]]
    for bit, name in ((4, 'PS_SMART_PERS'), (3, 'PS_AF'), (2, 'PS_TRIG'), (1, 'PS_SC_ADV'), (0, 'PS_SC_EN'),
                      (12, 'PS_SP')):
        if w & (1 << bit):
            parts.append(name)
    parts.append('PS_SPO=0x%s' % ('FF' if w & 0x0800 else '00'))
    parts.append('logic output' if w & 0x2000 else 'interrupt mode')
    parts.append('LED_I=%d mA' % LED_MA[(w >> 8) & 7])
    return ' '.join(parts)


def _int_flag(w):
    names = [name for bit, name in FLAGS if (w >> 8) & (1 << bit)]
    return ' '.join(names) if names else 'none'


class Decoder(srd.Decoder):
    api_version = 3
    id = 'vcnl4200'
    name = 'VCNL4200'
    longname = 'VCNL4200 long-distance proximity and ambient light sensor (I2C)'
    desc = 'Decode VCNL4200 I2C word transactions: ALS and PS configuration, thresholds, cancellation, data, interrupt flags and ID.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['vcnl4200']
    tags = ['IC', 'Sensor']

    annotations = (
        ('data',    'Register value'),
        ('warning', 'Warning'),
    )
    annotation_rows = (
        ('data',     'Data',     (ANN_DATA,)),
        ('warnings', 'Warnings', (ANN_WARNING,)),
    )

    def put(self, ss, es, out, data):
        if out == self.out_ann and data[0] == ANN_DATA:
            data = [data[0], _with_short(data[1])]
        super().put(ss, es, out, data)

    def __init__(self):
        self.reset()

    def reset(self):
        self.state = 'IDLE'      # IDLE | WAIT_CMD | WRITE | READ | IGNORE
        self.cmd = None          # command code of the last write phase
        self.buf = []            # (ss, es, byte) of the current data phase
        self.als_it = 0          # ALS_IT code from the last ALS_CONF write (50 ms)
        self.ps_hd = False       # PS_HD from the last PS_CONF2 write (reset: 12 bit)

    def start(self):
        self.out_ann = self.register(srd.OUTPUT_ANN)
        self.out_python = self.register(srd.OUTPUT_PYTHON)

    def _warn(self, ss, es, msg, short='WARN'):
        self.put(ss, es, self.out_ann, [ANN_WARNING, [msg, short]])

    def _word_text(self, cmd, w):
        if cmd == 0x00:
            return _als_conf(w)
        if cmd == 0x03:
            return _ps_conf12(w)
        if cmd == 0x04:
            return _ps_conf3_ms(w)
        if cmd in (0x01, 0x02):
            return '%d counts (%.2f lx at %d ms)' % (w, w * ALS_SENS[self.als_it], ALS_IT_MS[self.als_it])
        if cmd in (0x05, 0x06, 0x07, 0x08, 0x0A):
            return '%d counts' % w
        if cmd == 0x09:
            return '%d counts = %.2f lx (%d ms)' % (w, w * ALS_SENS[self.als_it], ALS_IT_MS[self.als_it])
        if cmd == 0x0D:
            return _int_flag(w)
        if cmd == 0x0E:
            if w & 0xF0FF == 0x1058:
                return '0x%04X (VCNL4200, version code %d)' % (w, (w >> 8) & 0x0F)
            return '0x%04X (unexpected)' % w
        return '0x%04X' % w

    def _emit(self, rw):
        cmd = self.cmd
        name = REGISTERS.get(cmd, 'reserved 0x%02X' % cmd)
        ss = self.buf[0][0]
        es = self.buf[-1][1]
        if len(self.buf) < 2:
            self._warn(ss, es, '%s %s: only %d byte(s), a word needs 2' % (rw, name, len(self.buf)), 'SHORT')
            return
        w = self.buf[0][2] | (self.buf[1][2] << 8)
        if rw == 'W':
            if cmd == 0x00:
                self.als_it = (w >> 6) & 3
            if cmd == 0x03:
                self.ps_hd = bool(w & 0x0800)
            if cmd in RESERVED and w & RESERVED[cmd]:
                self._warn(ss, es, 'Write to %s sets reserved bits 0x%04X (must stay 0)' % (name, w & RESERVED[cmd]), 'RSVD')
            if cmd == 0x00 and (w >> 8) != 0x01:
                self._warn(ss, es, 'ALS_CONF high byte 0x%02X (reserved, must stay 0x01)' % (w >> 8), 'ALS_H')
            if cmd == 0x03 and ((w >> 1) & 7) >= 6:
                self._warn(ss, es, 'PS_IT code %d is reserved' % ((w >> 1) & 7), 'PS_IT?')
            if cmd in READ_ONLY:
                self._warn(ss, es, 'Write to read-only %s' % name, 'RO')
            if cmd in (0x06, 0x07) and not self.ps_hd and w > 4095:
                self._warn(ss, es, '%s = %d exceeds the 12-bit PS range (PS_HD = 0)' % (name, w), 'PS>12b')
        elif cmd == 0x0D and (w >> 8):
            self._warn(ss, es, 'INT_FLAG read clears pending flags: %s' % _int_flag(w), 'CLR')
        self.put(ss, es, self.out_ann, [ANN_DATA, [
            '%s %s [0x%02X] = 0x%04X: %s' % (rw, name, cmd, w, self._word_text(cmd, w)),
            '%s %s 0x%04X' % (rw, name, w), name[:8]]])
        self.put(ss, es, self.out_python, ('REG_READ' if rw == 'R' else 'REG_WRITE', (cmd, w)))

    def decode(self, ss, es, data):
        ptype, pdata = data

        if ptype in ('START', 'START REPEAT'):
            self.state = 'IDLE'
            self.buf = []

        elif ptype == 'ADDRESS WRITE':
            self.state = 'WAIT_CMD' if pdata == ADDR else 'IGNORE'

        elif ptype == 'ADDRESS READ':
            self.state = 'READ' if pdata == ADDR else 'IGNORE'
            self.buf = []

        elif ptype == 'DATA WRITE':
            if self.state == 'WAIT_CMD':
                self.cmd = pdata
                if pdata not in REGISTERS:
                    self._warn(ss, es, 'Command code 0x%02X is reserved or outside 0x00-0x0E' % pdata, 'CMD?')
                self.put(ss, es, self.out_ann, [ANN_DATA, [
                    'COMMAND 0x%02X: %s' % (pdata, REGISTERS.get(pdata, 'reserved')),
                    'CMD %s' % REGISTERS.get(pdata, '0x%02X' % pdata), 'CMD']])
                self.state = 'WRITE'
                self.buf = []
            elif self.state == 'WRITE':
                self.buf.append((ss, es, pdata))

        elif ptype == 'DATA READ':
            if self.state == 'READ':
                self.buf.append((ss, es, pdata))

        elif ptype == 'STOP':
            if self.state in ('WRITE', 'READ') and self.buf and self.cmd is not None:
                self._emit('W' if self.state == 'WRITE' else 'R')
            self.state = 'IDLE'
            self.buf = []
