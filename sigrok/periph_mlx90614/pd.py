import sigrokdecode as srd

ADDRS = {0x5A}

CMD_EEPROM = 0x20
CMD_FLAGS = 0xF0
CMD_SLEEP = 0xFF

RAM_NAMES = {
    0x04: 'RAW_IR1',
    0x05: 'RAW_IR2',
    0x06: 'TA',
    0x07: 'TOBJ1',
    0x08: 'TOBJ2',
}

EEPROM_NAMES = {
    0x00: 'TOMAX',
    0x01: 'TOMIN',
    0x02: 'PWMCTRL',
    0x03: 'TA_RANGE',
    0x04: 'EMISSIVITY',
    0x05: 'CONFIG1',
    0x0E: 'SMBUS_ADDR',
    0x0F: 'CAL_0F',
    0x19: 'CAL_19',
    0x1C: 'ID_0',
    0x1D: 'ID_1',
    0x1E: 'ID_2',
    0x1F: 'ID_3',
}

PROTECTED = {0x0F, 0x19, 0x1C, 0x1D, 0x1E, 0x1F}
FIR = {4: 128, 5: 256, 6: 512, 7: 1024}

ANN_DATA = 0
ANN_STATUS = 1
ANN_WARNING = 2


def crc8(data):
    """SMBus PEC: CRC-8, polynomial x^8 + x^2 + x + 1, init 0."""
    crc = 0
    for b in data:
        crc ^= b & 0xFF
        for _ in range(8):
            crc = ((crc << 1) ^ 0x07) & 0xFF if crc & 0x80 else (crc << 1) & 0xFF
    return crc


def command_name(cmd):
    if cmd == CMD_FLAGS:
        return 'FLAGS'
    if cmd == CMD_SLEEP:
        return 'SLEEP'
    if cmd < 0x20:
        return 'RAM %s' % RAM_NAMES.get(cmd, '0x%02X' % cmd)
    if cmd < 0x40:
        return 'EEPROM %s' % EEPROM_NAMES.get(cmd - 0x20, '0x%02X' % (cmd - 0x20))
    return 'CMD 0x%02X' % cmd


def _config1(w):
    return ('IIR=%d FIR=%s GAIN=%d DUAL=%d KS=%s TEST=%d' % (
        w & 7, FIR.get((w >> 8) & 7, 'code%d' % ((w >> 8) & 7)), (w >> 11) & 7,
        (w >> 6) & 1, 'neg' if w & 0x80 else 'pos', (w >> 3) & 1))


def _flags(w):
    return 'EEBUSY=%d EE_DEAD=%d INIT=%d' % ((w >> 7) & 1, (w >> 5) & 1, (w >> 4) & 1)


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
    id = 'periph_mlx90614'
    name = 'MLX90614 (Periph)'
    longname = 'Melexis MLX90614 infra-red thermometer'
    desc = 'Decode MLX90614 SMBus word transfers with PEC verification.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['periph_mlx90614']
    tags = ['IC', 'Sensor']

    annotations = (
        ('data',    'Word value'),
        ('status',  'CONFIG1 / flags'),
        ('warning', 'Warning'),
    )
    annotation_rows = (
        ('data',     'Data',     (ANN_DATA,)),
        ('status',   'Status',   (ANN_STATUS,)),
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
        self.state = 'IDLE'         # IDLE | GET_CMD | WRITE | READ | IGNORE
        self.addr = None
        self.cmd = None
        self.buf = []               # (ss, es, byte) of the current data phase
        self.direction = None
        self.ids = {}               # ID word index -> value
        self.databuf = None
        self.is_read = False
        self.reg_ptr = None

    def start(self):
        self.out_ann = self.register(srd.OUTPUT_ANN)
        self.out_python = self.register(srd.OUTPUT_PYTHON)

    def _warn(self, ss, es, msg, tag):
        self.put(ss, es, self.out_ann, [ANN_WARNING, [msg, tag]])

    def _check_pec(self, rw, lsb, msb, pec, ss, es):
        sa_w = self.addr << 1
        if rw == 'R':
            ok = crc8([sa_w, self.cmd, sa_w | 1, lsb, msb]) == pec
            if not ok and self.cmd == CMD_FLAGS:
                ok = crc8([sa_w | 1, self.cmd, lsb, msb]) == pec
        else:
            ok = crc8([sa_w, self.cmd, lsb, msb]) == pec
        if not ok:
            self._warn(ss, es, 'PEC mismatch (0x%02X)' % pec, 'PEC!')

    def _word(self, rw, cmd, w, ss, es):
        """Annotate one decoded 16-bit word."""
        if cmd == CMD_FLAGS:
            self.put(ss, es, self.out_ann,
                     [ANN_STATUS, ['%s FLAGS [0x%04X] %s' % (rw, w, _flags(w)),
                                   '%s FLAGS 0x%04X' % (rw, w), 'FL']])
            self.put(ss, es, self.out_python, ('STATUS', (rw, cmd, w)))
            return
        if cmd < 0x20:
            name = RAM_NAMES.get(cmd, 'RAM 0x%02X' % cmd)
            if cmd in (0x06, 0x07, 0x08):
                if w & 0x8000:
                    self._warn(ss, es, '%s error flag set (0x%04X)' % (name, w), 'ERR')
                    self.put(ss, es, self.out_ann,
                             [ANN_DATA, ['%s %s [0x%04X] error flag' % (rw, name, w),
                                         '%s %s ERR' % (rw, name), 'ERR']])
                    return
                c = w * 0.02 - 273.15
                self.put(ss, es, self.out_ann,
                         [ANN_DATA, ['%s %s [0x%04X] %.2f °C' % (rw, name, w, c),
                                     '%s %s %.2f °C' % (rw, name, c), '%.1f°' % c]])
                self.put(ss, es, self.out_python, ('DATA', (rw, cmd, c)))
                return
            if cmd in (0x04, 0x05):
                v = -(w & 0x7FFF) if w & 0x8000 else w
                self.put(ss, es, self.out_ann,
                         [ANN_DATA, ['%s %s [0x%04X] %d' % (rw, name, w, v),
                                     '%s %s %d' % (rw, name, v), '%d' % v]])
                self.put(ss, es, self.out_python, ('DATA', (rw, cmd, v)))
                return
            self.put(ss, es, self.out_ann,
                     [ANN_DATA, ['%s %s 0x%04X' % (rw, name, w), '%s 0x%04X' % (rw, w), '%04X' % w]])
            self.put(ss, es, self.out_python, ('DATA', (rw, cmd, w)))
            return
        ee = cmd - CMD_EEPROM
        name = EEPROM_NAMES.get(ee, 'EE 0x%02X' % ee)
        if ee == 0x05:
            self.put(ss, es, self.out_ann,
                     [ANN_STATUS, ['%s CONFIG1 [0x%04X] %s' % (rw, w, _config1(w)),
                                   '%s CONFIG1 0x%04X' % (rw, w), 'CF']])
            self.put(ss, es, self.out_python, ('STATUS', (rw, cmd, w)))
            return
        if ee in (0x00, 0x01):
            c = w / 100.0 - 273.15
            text = ['%s %s [0x%04X] %.2f °C' % (rw, name, w, c), '%s %s %.2f °C' % (rw, name, c), '%.1f°' % c]
            value = c
        elif ee == 0x04:
            value = w / 65535.0
            text = ['%s EMISSIVITY [0x%04X] %.4f' % (rw, w, value), '%s ε %.3f' % (rw, value), 'ε%.2f' % value]
        elif ee == 0x0E:
            value = w & 0x7F
            text = ['%s SMBUS_ADDR [0x%04X] 0x%02X' % (rw, w, value), '%s ADDR 0x%02X' % (rw, value), 'A%02X' % value]
        elif 0x1C <= ee <= 0x1F:
            value = w
            self.ids[ee - 0x1C] = w
            text = ['%s %s 0x%04X' % (rw, name, w), '%s %s' % (rw, name), 'ID']
            if rw == 'R' and len(self.ids) == 4:
                full = sum(self.ids[i] << (16 * i) for i in range(4))
                text[0] += ' (ID 0x%016X)' % full
        else:
            value = w
            text = ['%s %s 0x%04X' % (rw, name, w), '%s 0x%04X' % (rw, w), '%04X' % w]
        self.put(ss, es, self.out_ann, [ANN_DATA, text])
        self.put(ss, es, self.out_python, ('DATA', (rw, cmd, value)))

    def _flush(self):
        """Annotate the data phase collected since the command / read address."""
        buf, self.buf = self.buf, []
        if not buf or self.cmd is None:
            return
        rw = 'W' if self.direction == 'W' else 'R'
        ss, es = buf[0][0], buf[-1][1]
        self.databuf = [b for _, _, b in buf]
        self.is_read = rw == 'R'
        self.reg_ptr = self.cmd
        if self.cmd == CMD_SLEEP and rw == 'W':
            pec = buf[0][2]
            if crc8([self.addr << 1, CMD_SLEEP]) != pec:
                self._warn(ss, es, 'Sleep PEC mismatch (0x%02X)' % pec, 'PEC!')
            self.put(ss, es, self.out_ann,
                     [ANN_DATA, ['Sleep (PEC 0x%02X)' % pec, 'Sleep', 'SLP']])
            self.put(ss, es, self.out_python, ('DATA', ('W', CMD_SLEEP, None)))
            return
        if len(buf) < 3:
            self._warn(ss, es, '%s of %d byte(s): SMBus word + PEC needs 3' % (
                'Read' if rw == 'R' else 'Write', len(buf)), 'LEN?')
            return
        lsb, msb, pec = buf[0][2], buf[1][2], buf[2][2]
        if rw == 'W':
            if self.cmd < 0x20 or self.cmd >= 0x40:
                self._warn(ss, es, 'Write to read-only command 0x%02X' % self.cmd, 'RO')
            elif (self.cmd - CMD_EEPROM) in PROTECTED:
                self._warn(ss, es, 'EEPROM write to protected cell 0x%02X' % (self.cmd - CMD_EEPROM), 'PROT')
        self._check_pec(rw, lsb, msb, pec, ss, es)
        self._word(rw, self.cmd, lsb | (msb << 8), ss, buf[1][1])

    def decode(self, ss, es, data):
        ptype, pdata = data

        if ptype == 'START':
            self.state = 'IDLE'
            self.buf = []

        elif ptype == 'START REPEAT':
            # Command write, repeated START, read: one word access.
            self._flush()
            self.state = 'IDLE'

        elif ptype == 'ADDRESS WRITE':
            if pdata in ADDRS:
                self.addr = pdata
                self.state = 'GET_CMD'
                self.direction = 'W'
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
            if self.state == 'GET_CMD':
                self.cmd = pdata
                self.state = 'WRITE'
                self.databuf = None
                if 0x40 <= pdata < 0xF0 or 0xF0 < pdata < 0xFF:
                    self._warn(ss, es, 'Unknown command 0x%02X' % pdata, 'CMD?')
                self.put(ss, es, self.out_ann,
                         [ANN_DATA, ['Command %s (0x%02X)' % (command_name(pdata), pdata),
                                     command_name(pdata), 'C%02X' % pdata]])
            elif self.state == 'WRITE':
                self.buf.append((ss, es, pdata))

        elif ptype == 'DATA READ':
            if self.state == 'READ':
                self.buf.append((ss, es, pdata))

        elif ptype == 'STOP':
            self._flush()
            self.state = 'IDLE'
