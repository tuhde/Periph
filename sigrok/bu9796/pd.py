import sigrokdecode as srd

ADDRESS = 0x3E
SEGMENTS = 15

ANN_DATA = 0
ANN_VALUE = 1
ANN_STATUS = 2
ANN_WARNING = 3

# DISCTL P3 P2 -> frame frequency (Hz) in normal / 200 Hz mode.
FRAME_RATES = ((80, 233), (71, 197), (64, 160), (50, 122))


def _with_short(strings):
    """Data annotations carry >= 3 tiers (long, medium, short); if a call site
    supplied fewer, derive the missing tier from the existing text so a narrow
    PulseView zoom still has something to show."""
    strings = list(strings)
    while 0 < len(strings) < 3:
        strings.append(strings[-1].split()[0][:8])
    return strings


def _coms(bits, count):
    lit = [str(n) for n in range(count) if bits & (1 << n)]
    return 'COM' + ','.join(lit) if lit else 'off'


class Decoder(srd.Decoder):
    api_version = 3
    id = 'bu9796'
    name = 'BU9796'
    longname = 'ROHM BU9796 (BU97960MUV) low duty LCD segment driver (I2C)'
    desc = 'Decode BU9796 I2C transactions: commands with the C bit, display data and the REG1/REG2 read-back.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['bu9796']
    tags = ['Display', 'IC']

    annotations = (
        ('data',    'Command / data byte'),
        ('value',   'Decoded register'),
        ('status',  'Display state'),
        ('warning', 'Warning'),
    )
    annotation_rows = (
        ('data',     'Data',     (ANN_DATA, ANN_VALUE)),
        ('status',   'Status',   (ANN_STATUS,)),
        ('warnings', 'Warnings', (ANN_WARNING,)),
    )

    def put(self, ss, es, out, data):
        if out == self.out_ann and data[0] in (ANN_DATA, ANN_VALUE, ANN_STATUS):
            data = [data[0], _with_short(data[1])]
        super().put(ss, es, out, data)

    def __init__(self):
        self.reset()

    def reset(self):
        self.samplerate = None
        self.state = 'IDLE'      # IDLE | CMD | DATA | READ | IGNORE
        self.ram_addr = 0        # DDRAM address for the next display data byte
        self.read_sel = None     # 0x0F / 0x10 after a read-mode ADSET
        self.duty8 = True        # from MODESET P0
        self.frsel = 0           # from MODESET P1
        self.on_ss = None        # sample of the last display-on ICSET
        self.frame_hz = 80

    def start(self):
        self.out_ann = self.register(srd.OUTPUT_ANN)
        self.out_python = self.register(srd.OUTPUT_PYTHON)

    def metadata(self, key, value):
        if key == srd.SRD_CONF_SAMPLERATE:
            self.samplerate = value

    def _warn(self, ss, es, msg, short='WARN'):
        self.put(ss, es, self.out_ann, [ANN_WARNING, [msg, short]])

    def _cmd(self, ss, es, text, medium, short):
        self.put(ss, es, self.out_ann, [ANN_DATA, [text, medium, short]])

    def _command(self, ss, es, b):
        c = b >> 7
        op = b & 0x7F
        tail = ' (C=%d)' % c
        self.put(ss, es, self.out_python, ('COMMAND', b))
        if op & 0x40 == 0:
            a = op & 0x3F
            if c and a in (0x0F, 0x10):
                self.read_sel = a
                self._cmd(ss, es, 'ADSET 0x%02X: select REG%d for read mode%s' % (b, 1 if a == 0x0F else 2, tail),
                          'ADSET REG%d' % (1 if a == 0x0F else 2), 'ADS')
            else:
                self._cmd(ss, es, 'ADSET 0x%02X: DDRAM address 0x%02X%s' % (b, a, tail), 'ADSET 0x%02X' % a, 'ADS')
                if a > 0x10 and c:
                    self._warn(ss, es, 'Read-mode ADSET 0x%02X selects neither REG1 (0x0F) nor REG2 (0x10)' % a, 'ADSET?')
                elif a > 0x0E:
                    self._warn(ss, es, 'Write address 0x%02X is above 0x0E; the chip resets it to 0' % a, 'ADDR?')
                    a = 0
                self.ram_addr = a
        elif op & 0x60 == 0x40:
            self._cmd(ss, es, 'EVRSET 0x%02X: EVR %d%s' % (b, op & 0x1F, tail), 'EVR %d' % (op & 0x1F), 'EVR')
        elif op & 0x70 == 0x60:
            p = (op >> 2) & 3
            self.frame_hz = FRAME_RATES[p][self.frsel]
            self._cmd(ss, es, 'DISCTL 0x%02X: frame %d Hz (normal) / %d Hz (200 Hz mode)%s'
                      % (b, FRAME_RATES[p][0], FRAME_RATES[p][1], tail), 'DISCTL P=%d' % p, 'DIS')
            if op & 0x03 != 0x02:
                self._warn(ss, es, 'DISCTL bits 1:0 must be 10', 'DISCTL?')
        elif op & 0x78 == 0x70:
            self._icset(ss, es, b, op, tail)
        elif op & 0x7C == 0x78:
            mode = {0: 'normal', 1: 'all pixels off', 2: 'all pixels on', 3: 'all pixels off (both set)'}[op & 3]
            self._cmd(ss, es, 'APCTL 0x%02X: %s%s' % (b, mode, tail), 'APCTL ' + mode.split(' (')[0], 'APC')
        else:
            self.duty8 = not op & 1
            self.frsel = (op >> 1) & 1
            duty = '1/8 duty, 1/4 bias' if self.duty8 else '1/4 duty, 1/3 bias'
            frm = '200 Hz mode' if self.frsel else 'normal frame mode'
            self._cmd(ss, es, 'MODESET 0x%02X: %s, %s%s' % (b, duty, frm, tail), 'MODESET ' + duty.split(',')[0], 'MOD')
        return c

    def _icset(self, ss, es, b, op, tail):
        p2, p1, p0 = (op >> 2) & 1, (op >> 1) & 1, op & 1
        if p1:
            self._cmd(ss, es, 'ICSET 0x%02X: software reset%s' % (b, tail), 'ICSET reset', 'RST')
            self.put(ss, es, self.out_ann, [ANN_STATUS, ['Software reset: display off, defaults restored', 'RESET', 'R']])
            if p2 or p0:
                self._warn(ss, es, 'Software reset combined with ICSET P2/P0; send 0xF2 on its own', 'RST?')
            self.duty8, self.frsel, self.frame_hz = True, 0, 80
            self.on_ss = None
            return
        wave = 'frame inversion' if p2 else 'line inversion'
        disp = 'display on' if p0 else 'display off'
        self._cmd(ss, es, 'ICSET 0x%02X: %s, %s%s' % (b, disp, wave, tail), 'ICSET ' + disp.split()[1], 'ICS')
        self.put(ss, es, self.out_ann, [ANN_STATUS, [disp.capitalize(), disp.split()[1].upper(), disp.split()[1][:2].upper()]])
        if p0:
            if self.on_ss is None:
                self.on_ss = ss
        else:
            if self.on_ss is not None and self.samplerate:
                dt = (ss - self.on_ss) / float(self.samplerate)
                frame = 1.0 / self.frame_hz
                if dt < frame:
                    self._warn(ss, es, 'Display off %.1f ms after display on (< one frame, %.1f ms)'
                               % (dt * 1000, frame * 1000), 'OFF<1F')
            self.on_ss = None

    def _data(self, ss, es, v):
        a = self.ram_addr
        if a >= SEGMENTS:
            self._warn(ss, es, 'Display data past address 0x0E (a command after display data is taken as data)',
                       'DATA?')
        if self.duty8:
            text = 'W RAM[0x%02X] = 0x%02X: SEG%d %s' % (a, v, a, _coms(v, 8))
        else:
            text = 'W RAM[0x%02X] = 0x%02X: col %d %s, col %d %s' % (a, v, a, _coms(v & 0x0F, 4),
                                                                   a + 1, _coms(v >> 4, 4))
        self.put(ss, es, self.out_ann, [ANN_DATA, [text, 'RAM[%d]=0x%02X' % (a, v), 'D']])
        self.put(ss, es, self.out_python, ('REG_WRITE', (a, v)))
        self.ram_addr = a + (1 if self.duty8 else 2)

    def _read(self, ss, es, v):
        if self.read_sel is None:
            self._warn(ss, es, 'Read without a REG1/REG2 selection (ADSET 0x8F / 0x90)', 'NO SEL')
            self.put(ss, es, self.out_ann, [ANN_DATA, ['R 0x%02X' % v, 'R 0x%02X' % v, 'R']])
            return
        self.put(ss, es, self.out_python, ('REG_READ', (self.read_sel, v)))
        if self.read_sel == 0x0F:
            text = 'R REG1 = 0x%02X: FRSEL=%d duty=%s reset=%d EVR=%d' % (
                v, v >> 7, '1/4' if v & 0x40 else '1/8', (v >> 5) & 1, v & 0x1F)
            self.put(ss, es, self.out_ann, [ANN_VALUE, [text, 'REG1 0x%02X' % v, 'R1']])
        else:
            text = 'R REG2 = 0x%02X: FR=%d %s display=%s APON=%d APOFF=%d' % (
                v, v >> 6, 'frame-inv' if v & 0x08 else 'line-inv', 'on' if v & 0x04 else 'off',
                (v >> 1) & 1, v & 1)
            self.put(ss, es, self.out_ann, [ANN_VALUE, [text, 'REG2 0x%02X' % v, 'R2']])
            if v & 0x30 != 0x20:
                self._warn(ss, es, 'REG2 bits 5:4 read 0x%X, expected 10' % ((v >> 4) & 3), 'REG2?')
        self.read_sel = None

    def decode(self, ss, es, data):
        ptype, pdata = data

        if ptype in ('START', 'START REPEAT'):
            self.state = 'IDLE'

        elif ptype == 'ADDRESS WRITE':
            self.state = 'CMD' if pdata == ADDRESS else 'IGNORE'

        elif ptype == 'ADDRESS READ':
            self.state = 'READ' if pdata == ADDRESS else 'IGNORE'

        elif ptype == 'DATA WRITE':
            if self.state == 'CMD':
                if self._command(ss, es, pdata) == 0:
                    self.state = 'DATA'
            elif self.state == 'DATA':
                self._data(ss, es, pdata)

        elif ptype == 'DATA READ':
            if self.state == 'READ':
                self._read(ss, es, pdata)

        elif ptype == 'STOP':
            self.state = 'IDLE'
