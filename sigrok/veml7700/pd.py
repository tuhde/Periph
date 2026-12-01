import sigrokdecode as srd

ADDR = 0x10

REGISTERS = {
    0x00: 'ALS_CONF_0',
    0x01: 'ALS_WH',
    0x02: 'ALS_WL',
    0x03: 'POWER_SAVING',
    0x04: 'ALS',
    0x05: 'WHITE',
    0x06: 'ALS_INT',
    0x07: 'ID',
}
READ_ONLY = (0x04, 0x05, 0x06, 0x07)
DEVICE_ID = 0xC481

# Reserved bits that must be written as 0.
RESERVED_CONF = 0xE40C        # ALS_CONF_0 bits 15:13, 10, 3:2
RESERVED_POWER_SAVING = 0xFFF8  # POWER_SAVING bits 15:3

GAINS = {0: 1.0, 1: 2.0, 2: 0.125, 3: 0.25}
GAIN_TEXT = {0: 'x1', 1: 'x2', 2: 'x1/8', 3: 'x1/4'}
IT_MS = {0b1100: 25, 0b1000: 50, 0b0000: 100, 0b0001: 200, 0b0010: 400, 0b0011: 800}
PERSISTENCE = (1, 2, 4, 8)

FLAG_LOW = 0x8000
FLAG_HIGH = 0x4000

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


def resolution(gain, it_ms):
    """Linear resolution in lx per count (0.0042 at gain x2, 800 ms)."""
    return 0.0042 * (800.0 / it_ms) * (2.0 / gain)


def _als_conf(w):
    it_code = (w >> 6) & 0xF
    it = '%d ms' % IT_MS[it_code] if it_code in IT_MS else 'reserved (%d)' % it_code
    parts = [
        'ALS_GAIN=%s' % GAIN_TEXT[(w >> 11) & 3],
        'ALS_IT=%s' % it,
        'ALS_PERS=%d' % PERSISTENCE[(w >> 4) & 3],
        'ALS_INT_EN=%s' % ('on' if w & 0x02 else 'off'),
        'ALS_SD=1 (shut down)' if w & 0x01 else 'ALS_SD=0 (on)',
    ]
    return ' '.join(parts)


def _power_saving(w):
    return 'PSM=%d %s' % (((w >> 1) & 3) + 1, 'enabled' if w & 1 else 'disabled')


def _als_int(w):
    flags = []
    if w & FLAG_LOW:
        flags.append('int_th_low')
    if w & FLAG_HIGH:
        flags.append('int_th_high')
    return ' '.join(flags) if flags else 'no flags'


class Decoder(srd.Decoder):
    api_version = 3
    id = 'veml7700'
    name = 'VEML7700'
    longname = 'VEML7700 ambient light sensor (I2C)'
    desc = 'Decode VEML7700 I2C word transactions: ALS_CONF_0, thresholds, power saving, ALS/WHITE data with lux, ALS_INT and ID.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['veml7700']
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
        self.conf = 0x0001       # ALS_CONF_0 from the last write (reset: x1, 100 ms, shut down)
        self.cmd_stopped = False  # the command write ended with STOP (no repeated start)

    def start(self):
        self.out_ann = self.register(srd.OUTPUT_ANN)
        self.out_python = self.register(srd.OUTPUT_PYTHON)

    def _warn(self, ss, es, msg, short='WARN'):
        self.put(ss, es, self.out_ann, [ANN_WARNING, [msg, short]])

    def _gain_it(self):
        gain = GAINS[(self.conf >> 11) & 3]
        it_ms = IT_MS.get((self.conf >> 6) & 0xF, 100)
        return gain, it_ms

    def _word_text(self, cmd, w):
        if cmd == 0x00:
            return _als_conf(w)
        if cmd in (0x01, 0x02):
            return '%d counts' % w
        if cmd == 0x03:
            return _power_saving(w)
        if cmd == 0x04:
            gain, it_ms = self._gain_it()
            return '%d counts, %.4g lx (gain x%g, %d ms)' % (w, w * resolution(gain, it_ms), gain, it_ms)
        if cmd == 0x05:
            return '%d counts' % w
        if cmd == 0x06:
            return _als_int(w)
        if cmd == 0x07:
            return '0x%04X (%s)' % (w, 'VEML7700' if w == DEVICE_ID else 'unexpected')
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
                if w & RESERVED_CONF:
                    self._warn(ss, es, 'Write to ALS_CONF_0 sets reserved bits 0x%04X (must stay 0)' % (w & RESERVED_CONF), 'RSVD')
                if ((w >> 6) & 0xF) not in IT_MS:
                    self._warn(ss, es, 'ALS_IT code %d is reserved' % ((w >> 6) & 0xF), 'IT?')
                self.conf = w
            elif cmd == 0x03:
                if w & RESERVED_POWER_SAVING:
                    self._warn(ss, es, 'Write to POWER_SAVING sets reserved bits 0x%04X (must stay 0)' % (w & RESERVED_POWER_SAVING), 'RSVD')
            elif cmd in READ_ONLY:
                self._warn(ss, es, 'Write to read-only %s' % name, 'RO')
        else:
            if self.cmd_stopped:
                self._warn(ss, es, 'Read of %s without a repeated start (STOP after the command)' % name, 'NO Sr')
            if cmd == 0x07 and w != DEVICE_ID:
                self._warn(ss, es, 'ID 0x%04X is not 0xC481' % w, 'ID?')
        self.put(ss, es, self.out_ann, [ANN_DATA, [
            '%s %s [0x%02X] = 0x%04X: %s' % (rw, name, cmd, w, self._word_text(cmd, w)),
            '%s %s 0x%04X' % (rw, name, w), name[:8]]])
        self.put(ss, es, self.out_python, ('REG_READ' if rw == 'R' else 'REG_WRITE', (cmd, w)))

    def decode(self, ss, es, data):
        ptype, pdata = data

        if ptype == 'START':
            self.state = 'IDLE'
            self.buf = []

        elif ptype == 'START REPEAT':
            self.cmd_stopped = False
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
                self.cmd_stopped = False
                if pdata > 0x07:
                    self._warn(ss, es, 'Command code 0x%02X is above 0x07' % pdata, 'CMD?')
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
            # A command write with no data bytes that ends in STOP selects the
            # register for a read that should have used a repeated start.
            self.cmd_stopped = self.state == 'WRITE' and not self.buf
            self.state = 'IDLE'
            self.buf = []
