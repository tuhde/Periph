import sigrokdecode as srd

ADDR = 0x10

REGISTERS = {
    0x00: 'UV_CONF',
    0x07: 'UVA_DATA',
    0x09: 'UVB_DATA',
    0x0A: 'UVCOMP1_DATA',
    0x0B: 'UVCOMP2_DATA',
    0x0C: 'ID',
}
RESERVED_CMDS = (0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x08)
READ_ONLY = (0x07, 0x09, 0x0A, 0x0B, 0x0C)
DATA_CMDS = (0x07, 0x09, 0x0A, 0x0B)

# UV_CONF: bit 7 and the high byte are reserved.
RESERVED_CONF = 0xFF80

UV_IT_MS = (50, 100, 200, 400, 800)

# Default UV-index coefficients (application note 84339, open air, 100 ms).
COEF_A, COEF_B, COEF_C, COEF_D = 2.22, 1.33, 2.95, 1.74
UVA_RESPONSE, UVB_RESPONSE = 0.001461, 0.002591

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


def _uv_conf(w):
    code = (w >> 4) & 7
    it = '%d ms' % UV_IT_MS[code] if code < len(UV_IT_MS) else 'reserved (%d)' % code
    parts = ['UV_IT=%s' % it, 'HD=%s' % ('high' if w & 0x08 else 'normal')]
    if w & 0x04:
        parts.append('UV_TRIG')
    parts.append('active force' if w & 0x02 else 'continuous')
    parts.append('SD (off)' if w & 0x01 else 'on')
    return ' '.join(parts)


def uv_index(uva, uvb, uvcomp1, uvcomp2, it_ms):
    """Compensated UV index with the default coefficients, responses scaled
    from 100 ms to ``it_ms``."""
    scale = 100.0 / it_ms
    uva_comp = uva - COEF_A * uvcomp1 - COEF_B * uvcomp2
    uvb_comp = uvb - COEF_C * uvcomp1 - COEF_D * uvcomp2
    return (uva_comp * UVA_RESPONSE * scale + uvb_comp * UVB_RESPONSE * scale) / 2


class Decoder(srd.Decoder):
    api_version = 3
    id = 'veml6075'
    name = 'VEML6075'
    longname = 'VEML6075 UVA and UVB light sensor (I2C)'
    desc = 'Decode VEML6075 I2C word transactions: UV_CONF, UVA/UVB/compensation data with the UV index, and ID.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['veml6075']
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
        self.it_code = 0         # UV_IT from the last UV_CONF write (reset: 50 ms)
        self.conf_es = None      # end sample of the last UV_CONF write
        self.cmd_stopped = False  # the command write ended with STOP (no repeated start)
        self.last = {}           # last word read per data command
        self.samplerate = None

    def metadata(self, key, value):
        if key == srd.SRD_CONF_SAMPLERATE:
            self.samplerate = value

    def start(self):
        self.out_ann = self.register(srd.OUTPUT_ANN)
        self.out_python = self.register(srd.OUTPUT_PYTHON)

    def _warn(self, ss, es, msg, short='WARN'):
        self.put(ss, es, self.out_ann, [ANN_WARNING, [msg, short]])

    def _it_ms(self):
        return UV_IT_MS[self.it_code] if self.it_code < len(UV_IT_MS) else UV_IT_MS[0]

    def _word_text(self, cmd, w):
        if cmd == 0x00:
            return _uv_conf(w)
        if cmd == 0x0B and all(c in self.last for c in (0x07, 0x09, 0x0A)):
            index = uv_index(self.last[0x07], self.last[0x09], self.last[0x0A], w, self._it_ms())
            return '%d counts, UV index %.2f (%d ms)' % (w, index, self._it_ms())
        if cmd in DATA_CMDS:
            return '%d counts' % w
        if cmd == 0x0C:
            return '0x%04X (%s)' % (w, 'VEML6075' if w & 0x0FFF == 0x0026 else 'unexpected')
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
                    self._warn(ss, es, 'Write to UV_CONF sets reserved bits 0x%04X (must stay 0)' % (w & RESERVED_CONF), 'RSVD')
                if ((w >> 4) & 7) >= len(UV_IT_MS):
                    self._warn(ss, es, 'UV_IT code %d is reserved' % ((w >> 4) & 7), 'IT?')
                self.it_code = (w >> 4) & 7
                self.conf_es = es
            elif cmd in READ_ONLY:
                self._warn(ss, es, 'Write to read-only %s' % name, 'RO')
            elif cmd in RESERVED_CMDS:
                self._warn(ss, es, 'Write to reserved command 0x%02X' % cmd, 'RSVD')
        else:
            if self.cmd_stopped:
                self._warn(ss, es, 'Read of %s without a repeated start (STOP after the command)' % name, 'NO Sr')
            if cmd in DATA_CMDS and self.conf_es is not None and self.samplerate:
                elapsed_ms = (ss - self.conf_es) * 1000.0 / self.samplerate
                if elapsed_ms < self._it_ms():
                    self._warn(ss, es, '%s read %.1f ms after the UV_CONF write, before one integration time (%d ms)'
                               % (name, elapsed_ms, self._it_ms()), 'EARLY')
            if cmd in DATA_CMDS:
                self.last[cmd] = w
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
                if pdata > 0x0C:
                    self._warn(ss, es, 'Command code 0x%02X is outside 0x00-0x0C' % pdata, 'CMD?')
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
