"""MLX90632 far-infrared thermometer (Melexis) sigrok protocol decoder."""

import sigrokdecode as srd

ADDRS = {0x3A, 0x3B}
GENERAL_CALL = 0x00

REG_I2C_ADDRESS = 0x3000
REG_CONTROL = 0x3001
REG_I2C_CMD = 0x3005
REG_STATUS = 0x3FFF
RAM_BASE = 0x4000
EE_FIRST = 0x2400
EE_LAST = 0x24FF
CMD_RESET = 0x0006
CMD_EE_UNLOCK = 0x554C
RESET_GUARD_S = 150e-6

# 32-bit calibration constants: name -> (LS-word address, scale exponent).
CAL32 = {
    'P_R': (0x240C, 8), 'P_G': (0x240E, 20), 'P_T': (0x2410, 44), 'P_O': (0x2412, 8),
    'Aa': (0x2414, 0), 'Ab': (0x2416, 0), 'Ba': (0x2418, 0), 'Bb': (0x241A, 0),
    'Ca': (0x241C, 0), 'Cb': (0x241E, 0), 'Da': (0x2420, 0), 'Db': (0x2422, 0),
    'Ea': (0x2424, 16), 'Eb': (0x2426, 8), 'Fa': (0x2428, 46), 'Fb': (0x242A, 36),
    'Ga': (0x242C, 36),
}
# 16-bit calibration constants: address -> (name, scale exponent).
CAL16 = {0x242E: ('Gb', 10), 0x242F: ('Ka', 10), 0x2430: ('Kb', 0),
         0x2481: ('Ha', 14), 0x2482: ('Hb', 10)}
# Constants the temperature formulas need.
NEEDED = ('P_R', 'P_G', 'P_T', 'P_O', 'Ea', 'Eb', 'Fa', 'Fb', 'Ga', 'Gb', 'Ka', 'Ha', 'Hb')

NAMES = {
    0x2405: 'ID0', 0x2406: 'ID1', 0x2407: 'ID2', 0x2408: 'ID_CRC16',
    0x2409: 'EE_PRODUCT_CODE', 0x240B: 'EE_VERSION',
    0x24D4: 'EE_CONTROL', 0x24D5: 'EE_I2C_ADDRESS', 0x24E1: 'EE_MEAS_1', 0x24E2: 'EE_MEAS_2',
    REG_I2C_ADDRESS: 'REG_I2C_ADDRESS', REG_CONTROL: 'REG_CONTROL', REG_I2C_CMD: 'REG_I2C_CMD',
    REG_STATUS: 'REG_STATUS',
}
for _name, (_a, _e) in CAL32.items():
    NAMES[_a] = 'EE_%s[15:0]' % _name
    NAMES[_a + 1] = 'EE_%s[31:16]' % _name
for _a, (_name, _e) in CAL16.items():
    NAMES[_a] = 'EE_%s' % _name

MODES = {0: 'halt', 1: 'sleep_step', 2: 'step', 3: 'continuous'}
MEAS = {0x00: 'medical', 0x11: 'extended'}

ANN_DATA = 0
ANN_STATUS = 1
ANN_TEMP = 2
ANN_WARNING = 3


def reg_name(a):
    if a in NAMES:
        return NAMES[a]
    if RAM_BASE <= a <= RAM_BASE + 59:
        return 'RAM_%d' % (a - RAM_BASE + 1)
    if 0x24C0 <= a <= 0x24CF:
        return 'EE_CUSTOMER_%X' % (a - 0x24C0)
    if EE_FIRST <= a <= EE_LAST:
        return 'EE 0x%04X' % a
    return 'REG 0x%04X' % a


def s16(w):
    return w - 0x10000 if w & 0x8000 else w


def s32(lo, hi):
    v = (hi << 16) | lo
    return v - 0x100000000 if v & 0x80000000 else v


def control_text(w):
    meas = (w >> 4) & 0x1F
    return 'mode=%s meas_select=0x%02X(%s) soc=%d sob=%d' % (
        MODES[(w >> 1) & 3], meas, MEAS.get(meas, '?'), (w >> 3) & 1, (w >> 11) & 1)


def status_text(w):
    return 'new_data=%d cycle_position=%d brown_out=%d eeprom_busy=%d device_busy=%d' % (
        w & 1, (w >> 2) & 0x1F, (w >> 8) & 1, (w >> 9) & 1, (w >> 10) & 1)


def temperatures(c, ram, position, extended):
    """Ambient and object temperature in °C from the calibration dict c and
    the RAM dict (1-based RAM index -> signed word); None if words are missing."""
    try:
        if extended:
            r = [ram[n] for n in range(52, 61)]
            amb_raw, ref_raw = r[2], r[5]
            s = (r[0] - r[1] - r[3] + r[4]) / 2.0 + r[6] + r[7]
            fa = c['Fa'] / 2
        else:
            r = [ram[n] for n in range(4, 10)]
            amb_raw, ref_raw = r[2], r[5]
            s = (r[3] + r[4]) / 2.0 if position == 2 else (r[0] + r[1]) / 2.0
            fa = c['Fa']
    except KeyError:
        return None
    vr_ta = ref_raw + c['Gb'] * (amb_raw / 12.0)
    if vr_ta == 0:
        return None
    amb = (amb_raw / 12.0) / vr_ta * 524288
    d = amb - c['P_R']
    ambient = c['P_O'] + d / c['P_G'] + c['P_T'] * d * d
    vr_to = ref_raw + c['Ka'] * (amb_raw / 12.0)
    if vr_to == 0:
        return None
    sto = (s / 12.0) / vr_to * 524288
    ta_dut = (amb - c['Eb']) / c['Ea'] + 25
    ta4 = (ta_dut + 273.15) ** 4
    to = 25.0
    for _ in range(3):
        alpha = fa * c['Ha'] * (1 + c['Ga'] * (to - 25) + c['Fb'] * (ta_dut - 25))
        x = sto / alpha + ta4 if alpha else -1
        if x <= 0:
            return None
        to = x ** 0.25 - 273.15 - c['Hb']
    return to, ambient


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
    id = 'mlx90632'
    name = 'MLX90632'
    longname = 'Melexis MLX90632 far-infrared thermometer'
    desc = 'Decode MLX90632 16-bit register accesses and compute temperatures.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['mlx90632']
    tags = ['IC', 'Sensor']

    annotations = (
        ('data',        'Register value'),
        ('status',      'REG_CONTROL / REG_STATUS'),
        ('temperature', 'Temperature'),
        ('warning',     'Warning'),
    )
    annotation_rows = (
        ('data',         'Data',        (ANN_DATA,)),
        ('status',       'Status',      (ANN_STATUS,)),
        ('temperatures', 'Temperature', (ANN_TEMP,)),
        ('warnings',     'Warnings',    (ANN_WARNING,)),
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
        ('REG_READ' | 'REG_WRITE', (command, bytes))."""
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
        self.samplerate = None
        self.state = 'IDLE'         # IDLE | PTR | WRITE | READ | GCALL | IGNORE
        self.addr = None
        self.ptr = []               # (ss, es, byte) of the register-address bytes
        self.buf = []               # (ss, es, byte) of the data phase
        self.reg = None             # current 16-bit register address
        self.direction = None
        self.reset_es = None        # end sample of the last reset command
        self.words = {}             # EEPROM words seen
        self.cal = {}               # scaled calibration constants
        self.ram = {}               # RAM index (1-based) -> signed word
        self.ram_fresh = set()      # RAM indices read since the last computation
        self.position = 1
        self.extended = False
        self.pending_clear = False  # a RAM set was read, new_data not yet cleared
        self.unlocked = False
        self.databuf = None
        self.is_read = False
        self.reg_ptr = None

    def start(self):
        self.out_ann = self.register(srd.OUTPUT_ANN)
        self.out_python = self.register(srd.OUTPUT_PYTHON)

    def metadata(self, key, value):
        if key == srd.SRD_CONF_SAMPLERATE:
            self.samplerate = value

    def _warn(self, ss, es, msg, tag):
        self.put(ss, es, self.out_ann, [ANN_WARNING, [msg, tag]])

    def _calibration(self, a, w):
        self.words[a] = w
        for name, (lo, e) in CAL32.items():
            if a in (lo, lo + 1) and lo in self.words and lo + 1 in self.words:
                v = s32(self.words[lo], self.words[lo + 1]) / float(2 ** e)
                self.cal[name] = v
                return name, v
        if a in CAL16:
            name, e = CAL16[a]
            v = s16(w) / float(2 ** e)
            self.cal[name] = v
            return name, v
        return None

    def _word(self, rw, a, w, ss, es):
        """Annotate one 16-bit word at register address a."""
        name = reg_name(a)
        if a == REG_CONTROL:
            self.put(ss, es, self.out_ann, [ANN_STATUS, ['%s %s [0x%04X] %s' % (rw, name, w, control_text(w)),
                                                         '%s CONTROL 0x%04X' % (rw, w), 'CTL']])
            self.put(ss, es, self.out_python, ('STATUS', (rw, a, w)))
            meas = (w >> 4) & 0x1F
            self.extended = meas == 0x11
            if rw == 'W' and meas not in MEAS:
                self._warn(ss, es, 'REG_CONTROL meas_select 0x%02X is not 0x00/0x11' % meas, 'MEAS?')
            return
        if a == REG_STATUS:
            self.put(ss, es, self.out_ann, [ANN_STATUS, ['%s %s [0x%04X] %s' % (rw, name, w, status_text(w)),
                                                         '%s STATUS 0x%04X' % (rw, w), 'ST']])
            self.put(ss, es, self.out_python, ('STATUS', (rw, a, w)))
            if rw == 'R':
                self.position = (w >> 2) & 0x1F
            elif not w & 1:
                self.pending_clear = False
            return
        if a == REG_I2C_CMD and rw == 'W':
            if w == CMD_RESET:
                text = ['W REG_I2C_CMD [0x0006] addressed reset', 'W reset', 'RST']
                self.reset_es = es
            elif w == CMD_EE_UNLOCK:
                text = ['W REG_I2C_CMD [0x554C] EEPROM unlock', 'W unlock', 'UNL']
                self.unlocked = True
            else:
                text = ['W REG_I2C_CMD 0x%04X' % w, 'W CMD 0x%04X' % w, 'CMD']
            self.put(ss, es, self.out_ann, [ANN_DATA, text])
            self.put(ss, es, self.out_python, ('DATA', (rw, a, w)))
            return
        if RAM_BASE <= a <= RAM_BASE + 59:
            n = a - RAM_BASE + 1
            v = s16(w)
            if rw == 'R':
                self.ram[n] = v
                self.ram_fresh.add(n)
            self.put(ss, es, self.out_ann, [ANN_DATA, ['%s %s [0x%04X] %d' % (rw, name, w, v),
                                                       '%s %s %d' % (rw, name, v), '%d' % v]])
            self.put(ss, es, self.out_python, ('DATA', (rw, a, v)))
            return
        if EE_FIRST <= a <= EE_LAST:
            if rw == 'W':
                if self.unlocked:
                    self._warn(ss, es, 'EEPROM write %s <- 0x%04X' % (name, w), 'EEW')
                else:
                    self._warn(ss, es, 'EEPROM write %s <- 0x%04X without unlock' % (name, w), 'EEW!')
                self.unlocked = False
            text, value = None, w
            if rw == 'R':
                cal = self._calibration(a, w)
                if cal is not None:
                    text = ['R %s [0x%04X] %s = %.6g' % (name, w, cal[0], cal[1]), 'R %s %.4g' % cal, cal[0]]
                    value = cal[1]
                elif a in (0x24E1, 0x24E2):
                    hz = 0.5 * (1 << ((w >> 8) & 7))
                    text = ['R %s [0x%04X] refresh rate %g Hz' % (name, w, hz), 'R %s %g Hz' % (name, hz), '%gHz' % hz]
            if text is None:
                text = ['%s %s 0x%04X' % (rw, name, w), '%s 0x%04X' % (rw, w), '%04X' % w]
            self.put(ss, es, self.out_ann, [ANN_DATA, text])
            self.put(ss, es, self.out_python, ('DATA', (rw, a, value)))
            return
        self.put(ss, es, self.out_ann, [ANN_DATA, ['%s %s 0x%04X' % (rw, name, w), '%s 0x%04X' % (rw, w), '%04X' % w]])
        self.put(ss, es, self.out_python, ('DATA', (rw, a, w)))

    def _ram_set(self, ss, es):
        """After a RAM read: warn on a missing new_data clear and compute the
        temperatures once a complete set and the calibration are known."""
        need = set(range(52, 61)) if self.extended else set(range(4, 10))
        if not need <= self.ram_fresh:
            return
        self.ram_fresh = set()
        if self.pending_clear:
            self._warn(ss, es, 'RAM set read again without clearing new_data', 'NEW?')
        self.pending_clear = True
        if not all(k in self.cal for k in NEEDED):
            return
        t = temperatures(self.cal, self.ram, self.position, self.extended)
        if t is None:
            return
        obj, amb = t
        self.put(ss, es, self.out_ann, [ANN_TEMP, ['Object %.2f °C, ambient %.2f °C' % (obj, amb),
                                                   'Obj %.2f °C' % obj, '%.1f°' % obj]])
        self.put(ss, es, self.out_python, ('TEMPERATURE', (obj, amb)))

    def _flush(self):
        """Annotate the data phase collected since the register address."""
        buf, self.buf = self.buf, []
        if not buf or self.reg is None:
            return
        rw = 'W' if self.direction == 'W' else 'R'
        ss, es = buf[0][0], buf[-1][1]
        self.databuf = [b for _, _, b in buf]
        self.is_read = rw == 'R'
        self.reg_ptr = self.reg
        if len(buf) % 2:
            self._warn(ss, es, '%s of %d byte(s): registers are 16-bit words' % (
                'Read' if rw == 'R' else 'Write', len(buf)), 'LEN?')
        ram = False
        for i in range(len(buf) // 2):
            a = (self.reg + i) & 0xFFFF
            w = (buf[2 * i][2] << 8) | buf[2 * i + 1][2]
            self._word(rw, a, w, buf[2 * i][0], buf[2 * i + 1][1])
            ram = ram or RAM_BASE <= a <= RAM_BASE + 59
        if ram and rw == 'R':
            self._ram_set(ss, es)

    def _address(self, ss, es):
        """Register address complete (two bytes)."""
        (s0, _, hi), (_, e1, lo) = self.ptr
        self.reg = (hi << 8) | lo
        self.databuf = None
        self.put(s0, e1, self.out_ann, [ANN_DATA, ['Register %s (0x%04X)' % (reg_name(self.reg), self.reg),
                                                   reg_name(self.reg), 'R%04X' % self.reg]])

    def _check_reset_guard(self, ss, es):
        if self.reset_es is None or not self.samplerate:
            return
        dt = (ss - self.reset_es) / float(self.samplerate)
        self.reset_es = None
        if dt < RESET_GUARD_S:
            self._warn(ss, es, 'Access %.0f µs after a reset (needs >= 150 µs)' % (dt * 1e6), 'RST!')

    def decode(self, ss, es, data):
        ptype, pdata = data

        if ptype == 'START':
            self.state = 'IDLE'
            self.buf = []

        elif ptype == 'START REPEAT':
            # Register address write, repeated START, read: one access.
            self._flush()
            self.state = 'IDLE'

        elif ptype == 'ADDRESS WRITE':
            if pdata in ADDRS:
                self._check_reset_guard(ss, es)
                self.addr = pdata
                self.state = 'PTR'
                self.ptr = []
                self.direction = 'W'
            elif pdata == GENERAL_CALL:
                self.state = 'GCALL'
                self.buf = []
            else:
                self.state = 'IGNORE'

        elif ptype == 'ADDRESS READ':
            if pdata in ADDRS:
                self.addr = pdata
                self.state = 'READ'
                self.direction = 'R'
            else:
                self.state = 'IGNORE'

        elif ptype == 'DATA WRITE':
            if self.state == 'PTR':
                self.ptr.append((ss, es, pdata))
                if len(self.ptr) == 2:
                    self._address(ss, es)
                    self.state = 'WRITE'
            elif self.state == 'WRITE':
                self.buf.append((ss, es, pdata))
            elif self.state == 'GCALL':
                self.buf.append((ss, es, pdata))

        elif ptype == 'DATA READ':
            if self.state == 'READ':
                self.buf.append((ss, es, pdata))

        elif ptype == 'STOP':
            if self.state == 'GCALL':
                buf, self.buf = self.buf, []
                if [b for _, _, b in buf] == [0x06]:
                    self.put(buf[0][0], buf[0][1], self.out_ann,
                             [ANN_DATA, ['General-call reset (all devices)', 'GC reset', 'GCR']])
                    self.reset_es = buf[0][1]
            else:
                self._flush()
            self.state = 'IDLE'
