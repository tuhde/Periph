import sigrokdecode as srd

ADDRS = (0x29, 0x28)

REGISTERS = {
    0x00: 'ENABLE',
    0x01: 'CONFIG',
    0x04: 'AILTL',
    0x05: 'AILTH',
    0x06: 'AIHTL',
    0x07: 'AIHTH',
    0x08: 'NPAILTL',
    0x09: 'NPAILTH',
    0x0A: 'NPAIHTL',
    0x0B: 'NPAIHTH',
    0x0C: 'PERSIST',
    0x11: 'PID',
    0x12: 'ID',
    0x13: 'STATUS',
    0x14: 'C0DATAL',
    0x15: 'C0DATAH',
    0x16: 'C1DATAL',
    0x17: 'C1DATAH',
}
# Low halves of the 16-bit registers (little endian).
WORD_PAIRS = {0x04: 'AILT', 0x06: 'AIHT', 0x08: 'NPAILT', 0x0A: 'NPAIHT', 0x14: 'CH0', 0x16: 'CH1'}
DATA_REGS = (0x14, 0x15, 0x16, 0x17)

SPECIAL = {
    0x04: 'set interrupt (forces AINT and NPINTR)',
    0x06: 'clear ALS interrupt',
    0x07: 'clear ALS and no-persist interrupt',
    0x0A: 'clear no-persist interrupt',
}

GAIN_NAME = ('low 1x', 'medium 25x', 'high 428x', 'max 9876x')
GAIN_FACTOR = (1.0, 25.0, 428.0, 9876.0)
PERSIST_CYCLES = (0, 1, 2, 3, 5, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55, 60)

ANN_DATA = 0
ANN_WARNING = 1


def _lux(ch0, ch1, again, atime):
    """ams DN40 lux formula (nominal gain factors, GA x DF = 408)."""
    if ch0 <= 0:
        return 0.0
    cpl = (atime + 1) * 100.0 * GAIN_FACTOR[again] / 408.0
    return (ch0 - ch1) * (1.0 - ch1 / ch0) / cpl


def _saturation(atime):
    return 36863 if atime == 0 else 65535


def _with_short(strings):
    """Data annotations carry >= 3 tiers (long, medium, short); if a call site
    supplied fewer, derive the missing tier from the existing text so a narrow
    PulseView zoom still has something to show."""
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
    id = 'tsl2591'
    name = 'TSL2591'
    longname = 'TSL2591 light-to-digital converter (I2C)'
    desc = 'Decode TSL2591 I2C command-byte transactions: enable, config, thresholds, persistence, status, ID, special functions and ADC data.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['tsl2591']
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
        self.ptr = None          # register address from the last command byte
        self.buf = []            # (ss, es, byte) of the current data phase
        self.again = 1           # from the last CONFIG write seen (medium)
        self.atime = 0           # 100 ms
        self.valid = True        # AVALID seen since the ALS was (re)enabled

    def start(self):
        self.out_ann = self.register(srd.OUTPUT_ANN)
        self.out_python = self.register(srd.OUTPUT_PYTHON)

    def _warn(self, ss, es, msg, short='WARN'):
        self.put(ss, es, self.out_ann, [ANN_WARNING, [msg, short]])

    def _reg_text(self, reg, val):
        if reg == 0x00:
            bits = [name for bit, name in ((7, 'NPIEN'), (6, 'SAI'), (4, 'AIEN'), (1, 'AEN'), (0, 'PON')) if val & (1 << bit)]
            return ' '.join(bits) if bits else 'powered down'
        if reg == 0x01:
            text = 'AGAIN=%s ATIME=%d ms' % (GAIN_NAME[(val >> 4) & 3], ((val & 7) + 1) * 100 if (val & 7) <= 5 else 0)
            if (val & 7) > 5:
                text += ' (reserved ATIME %d)' % (val & 7)
            if val & 0x80:
                text = 'SRESET ' + text
            return text
        if reg == 0x0C:
            return 'APERS=%d (%d cycles)' % (val & 0x0F, PERSIST_CYCLES[val & 0x0F])
        if reg == 0x11:
            return 'PID=%d' % ((val >> 4) & 3)
        if reg == 0x12:
            return 'ID=0x%02X (%s)' % (val, 'TSL2591' if val == 0x50 else 'unexpected')
        if reg == 0x13:
            bits = [name for bit, name in ((5, 'NPINTR'), (4, 'AINT'), (0, 'AVALID')) if val & (1 << bit)]
            return ' '.join(bits) if bits else 'none'
        return '0x%02X' % val

    def _emit_bytes(self, rw, start_reg):
        """Annotate the data bytes of one transaction, register by register
        (16-bit pairs and the four ADC bytes are combined)."""
        reg = start_reg
        i = 0
        channels = {}
        while i < len(self.buf):
            ss, es, val = self.buf[i]
            if reg in WORD_PAIRS and i + 1 < len(self.buf):
                _ss2, es2, val2 = self.buf[i + 1]
                word = val | (val2 << 8)
                label = WORD_PAIRS[reg]
                if reg in (0x14, 0x16):
                    channels[0 if reg == 0x14 else 1] = (ss, es2, word)
                    self.put(ss, es2, self.out_ann, [ANN_DATA, [
                        '%s %s [0x%02X] = %d counts' % (rw, label, reg, word), '%s %d' % (label, word), label]])
                else:
                    self.put(ss, es2, self.out_ann, [ANN_DATA, [
                        '%s %s [0x%02X] = %d counts (CH0 threshold)' % (rw, label, reg, word),
                        '%s %s %d' % (rw, label, word), label]])
                self.put(ss, es2, self.out_python, ('REG_READ' if rw == 'R' else 'REG_WRITE', (reg, word)))
                reg += 2
                i += 2
                continue
            name = REGISTERS.get(reg, 'reserved 0x%02X' % reg)
            if rw == 'W' and reg == 0x01:
                self.again = (val >> 4) & 3
                self.atime = min(val & 7, 5)
                self.valid = False
            if rw == 'W' and reg == 0x00 and (val & 0x03) == 0x03:
                self.valid = False
            if rw == 'R' and reg == 0x13 and val & 0x01:
                self.valid = True
            self.put(ss, es, self.out_ann, [ANN_DATA, [
                '%s %s [0x%02X] = 0x%02X: %s' % (rw, name, reg, val, self._reg_text(reg, val)),
                '%s %s 0x%02X' % (rw, name, val), name[:8]]])
            self.put(ss, es, self.out_python, ('REG_READ' if rw == 'R' else 'REG_WRITE', (reg, val)))
            reg += 1
            i += 1
        if 0 in channels and 1 in channels:
            ss = channels[0][0]
            es = channels[1][1]
            c0, c1 = channels[0][2], channels[1][2]
            limit = _saturation(self.atime)
            if c0 >= limit or c1 >= limit:
                self._warn(ss, es, 'Saturated channel (CH0 %d, CH1 %d, full scale %d): lux is invalid' % (c0, c1, limit), 'SAT')
            else:
                lux = _lux(c0, c1, self.again, self.atime)
                self.put(ss, es, self.out_ann, [ANN_DATA, [
                    'LUX %.2f lx (CH0 %d, CH1 %d, %s, %d ms)' % (lux, c0, c1, GAIN_NAME[self.again], (self.atime + 1) * 100),
                    'LUX %.1f' % lux, 'LUX']])
        elif channels:
            for ch, (ss, es, word) in channels.items():
                if word >= _saturation(self.atime):
                    self._warn(ss, es, 'Saturated CH%d (%d counts)' % (ch, word), 'SAT')

    def decode(self, ss, es, data):
        ptype, pdata = data

        if ptype in ('START', 'START REPEAT'):
            self.state = 'IDLE'
            self.buf = []

        elif ptype == 'ADDRESS WRITE':
            self.state = 'WAIT_CMD' if pdata in ADDRS else 'IGNORE'

        elif ptype == 'ADDRESS READ':
            self.state = 'READ' if pdata in ADDRS else 'IGNORE'
            self.buf = []

        elif ptype == 'DATA WRITE':
            if self.state == 'WAIT_CMD':
                cmd = pdata
                transaction = (cmd >> 5) & 3
                addr = cmd & 0x1F
                if not cmd & 0x80:
                    self._warn(ss, es, 'Command byte 0x%02X has CMD = 0: the chip ignores it' % cmd, 'CMD=0')
                if transaction == 3:
                    text = SPECIAL.get(addr)
                    self.put(ss, es, self.out_ann, [ANN_DATA, [
                        'SPECIAL FUNCTION 0x%02X: %s' % (cmd, text or 'undocumented'),
                        'SF 0x%02X' % cmd, 'SF']])
                    self.put(ss, es, self.out_python, ('COMMAND', cmd))
                    if text is None:
                        self._warn(ss, es, 'Undocumented special function 0x%02X' % cmd, 'SF?')
                    self.state = 'IGNORE'
                    return
                if transaction != 1:
                    self._warn(ss, es, 'Command byte 0x%02X uses reserved TRANSACTION %d' % (cmd, transaction), 'TRANS?')
                self.put(ss, es, self.out_ann, [ANN_DATA, [
                    'COMMAND 0x%02X: %s' % (cmd, REGISTERS.get(addr, 'reserved 0x%02X' % addr)),
                    'CMD %s' % REGISTERS.get(addr, '0x%02X' % addr), 'CMD']])
                self.ptr = addr
                self.state = 'WRITE'
                self.buf = []
            elif self.state == 'WRITE':
                self.buf.append((ss, es, pdata))

        elif ptype == 'DATA READ':
            if self.state == 'READ':
                self.buf.append((ss, es, pdata))

        elif ptype == 'STOP':
            if self.state == 'WRITE' and self.buf and self.ptr is not None:
                self._emit_bytes('W', self.ptr)
            elif self.state == 'READ' and self.buf and self.ptr is not None:
                if not self.valid and any((self.ptr + k) in DATA_REGS for k in range(len(self.buf))):
                    self._warn(self.buf[0][0], self.buf[-1][1],
                               'ADC data read before STATUS.AVALID was seen', 'AVALID?')
                self._emit_bytes('R', self.ptr)
            self.state = 'IDLE'
            self.buf = []
