"""MLX90640 32 x 24 far-infrared thermal array (Melexis) sigrok protocol decoder."""

import sigrokdecode as srd

DEFAULT_ADDR = 0x33

RAM_BASE = 0x0400
RAM_PIXELS_LAST = 0x06FF
RAM_LAST = 0x073F
EE_FIRST = 0x2400
EE_PIXELS = 0x2440
EE_LAST = 0x273F
REG_STATUS = 0x8000
REG_CONTROL1 = 0x800D
REG_CONTROL2 = 0x800E
REG_I2C_CONFIG = 0x800F
REG_I2C_ADDRESS = 0x8010

AUX_NAMES = {
    0x0700: 'Ta_Vbe', 0x0708: 'CP_SP0', 0x070A: 'GAIN', 0x0720: 'Ta_PTAT',
    0x0728: 'CP_SP1', 0x072A: 'VDDpix',
}

EE_NAMES = {
    0x240C: 'EE_CONTROL1', 0x240D: 'EE_CONTROL2', 0x240E: 'EE_I2C_CONFIG', 0x240F: 'EE_I2C_ADDRESS',
    0x2410: 'EE_SCALE_OCC/ALPHA_PTAT', 0x2411: 'EE_PIX_OS_AVERAGE',
    0x2420: 'EE_SCALE_ACC/ALPHA', 0x2421: 'EE_PIX_SENS_AVERAGE',
    0x2430: 'EE_GAIN', 0x2431: 'EE_PTAT_25', 0x2432: 'EE_KV_KT_PTAT', 0x2433: 'EE_KV_VDD/VDD_25',
    0x2434: 'EE_KV_AVG', 0x2435: 'EE_IL_CHESS', 0x2436: 'EE_KTA_AVG_ODD', 0x2437: 'EE_KTA_AVG_EVEN',
    0x2438: 'EE_RES/KV/KTA_SCALE', 0x2439: 'EE_ALPHA_CP', 0x243A: 'EE_OFFSET_CP', 0x243B: 'EE_KV/KTA_CP',
    0x243C: 'EE_KSTA/TGC', 0x243D: 'EE_KSTO_1_2', 0x243E: 'EE_KSTO_3_4', 0x243F: 'EE_CT_STEP',
}
for _i in range(6):
    EE_NAMES[0x2412 + _i] = 'EE_OCC_ROW_%d-%d' % (4 * _i + 1, 4 * _i + 4)
    EE_NAMES[0x2422 + _i] = 'EE_ACC_ROW_%d-%d' % (4 * _i + 1, 4 * _i + 4)
for _i in range(8):
    EE_NAMES[0x2418 + _i] = 'EE_OCC_COL_%d-%d' % (4 * _i + 1, 4 * _i + 4)
    EE_NAMES[0x2428 + _i] = 'EE_ACC_COL_%d-%d' % (4 * _i + 1, 4 * _i + 4)

RESOLUTION = {0: '16 bit', 1: '17 bit', 2: '18 bit', 3: '19 bit'}

ANN_DATA = 0
ANN_STATUS = 1
ANN_PIXEL = 2
ANN_WARNING = 3


def reg_name(a):
    if RAM_BASE <= a <= RAM_PIXELS_LAST:
        p = a - RAM_BASE
        return 'PIXEL_%d' % p
    if RAM_PIXELS_LAST < a <= RAM_LAST:
        return AUX_NAMES.get(a, 'AUX_0x%04X' % a)
    if EE_PIXELS <= a <= EE_LAST:
        return 'EE_PIXEL_%d' % (a - EE_PIXELS)
    if EE_FIRST <= a <= EE_LAST:
        return EE_NAMES.get(a, 'EE_0x%04X' % a)
    if a == REG_STATUS:
        return 'STATUS'
    if a == REG_CONTROL1:
        return 'CONTROL1'
    if a == REG_CONTROL2:
        return 'CONTROL2'
    if a == REG_I2C_CONFIG:
        return 'I2C_CONFIG'
    if a == REG_I2C_ADDRESS:
        return 'I2C_ADDRESS'
    return 'REG_0x%04X' % a


def s16(w):
    return w - 0x10000 if w & 0x8000 else w


def status_text(w):
    return 'last_subpage=%d new_data=%d en_overwrite=%d start_of_measurement=%d' % (
        w & 7, (w >> 3) & 1, (w >> 4) & 1, (w >> 5) & 1)


def control_text(w):
    select = (w >> 4) & 7
    return ('pattern=%s resolution=%s refresh=%g Hz subpages_mode=%d data_hold=%d subpage_repeat=%d select_subpage=%d' % (
        'chess' if w & 0x1000 else 'interleaved', RESOLUTION[(w >> 10) & 3], 0.5 * (1 << ((w >> 7) & 7)),
        w & 1, (w >> 2) & 1, (w >> 3) & 1, select))


def i2c_config_text(w):
    return 'fm+=%s threshold=%s sda_current_limit=%s' % (
        'off' if w & 1 else 'on', '1.8 V' if w & 2 else 'VDD', 'off' if w & 4 else 'on')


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
    id = 'mlx90640'
    name = 'MLX90640'
    longname = 'Melexis MLX90640 32x24 thermal array'
    desc = 'Decode MLX90640 16-bit register accesses, status and control registers.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['mlx90640']
    tags = ['IC', 'Sensor']

    options = (
        {'id': 'address', 'desc': 'I2C address (7-bit)', 'default': DEFAULT_ADDR},
    )

    annotations = (
        ('data',    'Register value'),
        ('status',  'STATUS / CONTROL1 / I2C_CONFIG'),
        ('pixel',   'Pixel raw value'),
        ('warning', 'Warning'),
    )
    annotation_rows = (
        ('data',     'Data',     (ANN_DATA,)),
        ('status',   'Status',   (ANN_STATUS,)),
        ('pixels',   'Pixels',   (ANN_PIXEL,)),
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
        self.state = 'IDLE'         # IDLE | PTR | WRITE | READ | IGNORE
        self.ptr = []               # (ss, es, byte) of the register-address bytes
        self.buf = []               # (ss, es, byte) of the data phase
        self.reg = None             # current 16-bit register address
        self.direction = None
        self.new_data_seen = False  # a status read showed new_data = 1
        self.pending_clear = False  # a subpage was read, new_data not yet cleared
        self.erased = set()         # EEPROM addresses erased (0x0000 written)
        self.databuf = None
        self.is_read = False
        self.reg_ptr = None

    def start(self):
        self.out_ann = self.register(srd.OUTPUT_ANN)
        self.out_python = self.register(srd.OUTPUT_PYTHON)

    def _addresses(self):
        return {DEFAULT_ADDR, self.options['address']}

    def _warn(self, ss, es, msg, tag):
        self.put(ss, es, self.out_ann, [ANN_WARNING, [msg, tag]])

    def _word(self, rw, a, w, ss, es):
        """Annotate one 16-bit word at register address a."""
        name = reg_name(a)
        if a in (REG_STATUS, REG_CONTROL1, REG_I2C_CONFIG):
            text = {REG_STATUS: status_text, REG_CONTROL1: control_text, REG_I2C_CONFIG: i2c_config_text}[a](w)
            self.put(ss, es, self.out_ann, [ANN_STATUS, ['%s %s [0x%04X] %s' % (rw, name, w, text),
                                                         '%s %s 0x%04X' % (rw, name, w), name[:8]]])
            self.put(ss, es, self.out_python, ('STATUS', (rw, a, w)))
            if a == REG_STATUS:
                if rw == 'R' and w & 0x0008:
                    self.new_data_seen = True
                elif rw == 'W' and not w & 0x0008:
                    self.pending_clear = False
                    self.new_data_seen = False
            return
        if RAM_BASE <= a <= RAM_LAST:
            v = s16(w)
            if a <= RAM_PIXELS_LAST:
                p = a - RAM_BASE
                self.put(ss, es, self.out_ann, [ANN_PIXEL, ['%s pixel %d (row %d, column %d) %d' % (rw, p, p // 32, p % 32, v),
                                                            '%s P%d %d' % (rw, p, v), '%d' % v]])
            else:
                self.put(ss, es, self.out_ann, [ANN_DATA, ['%s %s [0x%04X] %d' % (rw, name, w, v),
                                                           '%s %s %d' % (rw, name, v), '%d' % v]])
            self.put(ss, es, self.out_python, ('DATA', (rw, a, v)))
            if rw == 'W':
                self._warn(ss, es, 'Write to read-only RAM %s' % name, 'RO!')
            return
        if EE_FIRST <= a <= EE_LAST:
            if rw == 'W':
                if w == 0x0000:
                    self.erased.add(a)
                    self._warn(ss, es, 'EEPROM erase %s' % name, 'EEE')
                elif a in self.erased:
                    self.erased.discard(a)
                    self._warn(ss, es, 'EEPROM write %s <- 0x%04X' % (name, w), 'EEW')
                else:
                    self._warn(ss, es, 'EEPROM write %s <- 0x%04X without a preceding erase' % (name, w), 'EEW!')
            if a == 0x240F:
                text = ['%s %s [0x%04X] address 0x%02X' % (rw, name, w, w & 0x7F), '%s addr 0x%02X' % (rw, w & 0x7F), 'ADDR']
            elif a == 0x240C:
                text = ['%s %s [0x%04X] %s' % (rw, name, w, control_text(w)), '%s %s 0x%04X' % (rw, name, w), 'EECTL1']
            else:
                text = ['%s %s 0x%04X' % (rw, name, w), '%s 0x%04X' % (rw, w), '%04X' % w]
            self.put(ss, es, self.out_ann, [ANN_DATA, text])
            self.put(ss, es, self.out_python, ('DATA', (rw, a, w)))
            return
        self.put(ss, es, self.out_ann, [ANN_DATA, ['%s %s 0x%04X' % (rw, name, w), '%s 0x%04X' % (rw, w), '%04X' % w]])
        self.put(ss, es, self.out_python, ('DATA', (rw, a, w)))
        if rw == 'W' and a not in (REG_CONTROL2, REG_I2C_ADDRESS):
            self._warn(ss, es, 'Write to reserved register %s' % name, 'RSV!')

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
        pixels = False
        for i in range(len(buf) // 2):
            a = (self.reg + i) & 0xFFFF
            pixels = pixels or RAM_BASE <= a <= RAM_PIXELS_LAST
        if pixels and rw == 'R':
            if self.pending_clear:
                self._warn(ss, es, 'Subpage read again without clearing new_data', 'NEW?')
            elif not self.new_data_seen:
                self._warn(ss, es, 'RAM read without a preceding new_data = 1', 'NEW!')
        for i in range(len(buf) // 2):
            a = (self.reg + i) & 0xFFFF
            w = (buf[2 * i][2] << 8) | buf[2 * i + 1][2]
            self._word(rw, a, w, buf[2 * i][0], buf[2 * i + 1][1])
        if pixels and rw == 'R' and (self.reg + len(buf) // 2 - 1) >= RAM_PIXELS_LAST:
            # The pixel block was read to its end: a complete subpage transfer.
            self.pending_clear = True

    def _address(self, ss, es):
        """Register address complete (two bytes)."""
        (s0, _, hi), (_, e1, lo) = self.ptr
        self.reg = (hi << 8) | lo
        self.databuf = None
        self.put(s0, e1, self.out_ann, [ANN_DATA, ['Register %s (0x%04X)' % (reg_name(self.reg), self.reg),
                                                   reg_name(self.reg), 'R%04X' % self.reg]])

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
            if pdata in self._addresses():
                self.state = 'PTR'
                self.ptr = []
                self.direction = 'W'
            else:
                self.state = 'IGNORE'

        elif ptype == 'ADDRESS READ':
            if pdata in self._addresses():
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

        elif ptype == 'DATA READ':
            if self.state == 'READ':
                self.buf.append((ss, es, pdata))

        elif ptype == 'STOP':
            self._flush()
            self.state = 'IDLE'
