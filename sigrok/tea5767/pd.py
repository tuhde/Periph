import sigrokdecode as srd

ADDR = 0x60
F_IF_HZ = 225000

ANN_WRITE = 0
ANN_READ = 1
ANN_STATUS = 2
ANN_TIMING = 3
ANN_WARNING = 4

SSL_NAMES = {0: 'not allowed', 1: 'low (5)', 2: 'mid (7)', 3: 'high (10)'}


def _with_short(strings):
    """Data/status annotations carry >= 3 tiers (long, medium, short); derive a
    missing short tier from the existing text."""
    strings = list(strings)
    while 0 < len(strings) < 3:
        strings.append(strings[-1].split()[0][:8])
    return strings


def _clock(pllref, xtal):
    """(name, fref in Hz) for the PLLREF/XTAL pair, or (name, None) if not allowed."""
    if pllref and xtal:
        return 'not allowed', None
    if pllref:
        return '6.5 MHz', 50000
    if xtal:
        return '32.768 kHz', 32768
    return '13 MHz', 50000


def _pll_to_mhz(pll, high_side, fref):
    if fref is None:
        return None
    lo = pll * fref / 4.0
    f = lo - F_IF_HZ if high_side else lo + F_IF_HZ
    return round(f / 50000.0) * 0.05


def _flags(pairs):
    names = [name for on, name in pairs if on]
    return ','.join(names) if names else '-'


class Decoder(srd.Decoder):
    api_version = 3
    id = 'tea5767'
    name = 'TEA5767'
    longname = 'NXP TEA5767 FM stereo radio (I2C)'
    desc = 'Decode the TEA5767 fixed 5-byte control writes and 5-byte status reads.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['tea5767']
    tags = ['IC', 'Wireless/RF']

    annotations = (
        ('write', 'Control byte written'),
        ('read', 'Status byte read'),
        ('status', 'Tuner status'),
        ('timing', 'Timing marker'),
        ('warning', 'Warning'),
    )
    annotation_rows = (
        ('data', 'Data', (ANN_WRITE, ANN_READ)),
        ('status', 'Status', (ANN_STATUS,)),
        ('timing', 'Timing', (ANN_TIMING,)),
        ('warnings', 'Warnings', (ANN_WARNING,)),
    )

    def __init__(self):
        self.reset()

    def reset(self):
        self.state = 'IDLE'        # IDLE | WRITE | READ | IGNORE
        self.bytes = []            # (ss, es, value) of the current data phase
        self.ss_start = 0          # sample of the current START
        self.high_side = True      # HLSI of the last complete write
        self.fref = 32768          # PLL comparison frequency of the last complete write
        self.write_done = False    # a complete write is waiting for its tune_settle_done

    def start(self):
        self.out_ann = self.register(srd.OUTPUT_ANN)
        self.out_python = self.register(srd.OUTPUT_PYTHON)

    def put(self, ss, es, out, data):
        if out == self.out_ann and data[0] in (ANN_WRITE, ANN_READ, ANN_STATUS):
            data = [data[0], _with_short(data[1])]
        super().put(ss, es, out, data)

    def _ann(self, ss, es, cls, strings):
        self.put(ss, es, self.out_ann, [cls, strings])

    def _warn(self, ss, es, msg, short):
        self._ann(ss, es, ANN_WARNING, [msg, short])

    # ---- write block ----------------------------------------------------

    def _write_byte(self, idx, ss, es, v, w):
        if idx == 0:
            self._ann(ss, es, ANN_WRITE, [
                'W1 0x%02X: MUTE=%d SM=%d PLL[13:8]=0x%02X' % (v, v >> 7, (v >> 6) & 1, v & 0x3F),
                'W1 MUTE=%d SM=%d' % (v >> 7, (v >> 6) & 1), 'W1'])
        elif idx == 1:
            pll = ((w[0] & 0x3F) << 8) | v if w else v
            self._ann(ss, es, ANN_WRITE, ['W2 0x%02X: PLL[7:0] (PLL word %d)' % (v, pll), 'W2 PLL %d' % pll, 'W2'])
        elif idx == 2:
            self._ann(ss, es, ANN_WRITE, [
                'W3 0x%02X: SUD=%s SSL=%s HLSI=%s [%s]' % (
                    v, 'up' if v & 0x80 else 'down', SSL_NAMES[(v >> 5) & 3],
                    'high' if v & 0x10 else 'low',
                    _flags([(v & 0x08, 'MS'), (v & 0x04, 'MR'), (v & 0x02, 'ML'), (v & 0x01, 'SWP1')])),
                'W3 0x%02X' % v, 'W3'])
        elif idx == 3:
            self._ann(ss, es, ANN_WRITE, [
                'W4 0x%02X: BL=%s [%s]' % (v, 'Japan' if v & 0x20 else 'US/Europe', _flags([
                    (v & 0x80, 'SWP2'), (v & 0x40, 'STBY'), (v & 0x10, 'XTAL'), (v & 0x08, 'SMUTE'),
                    (v & 0x04, 'HCC'), (v & 0x02, 'SNC'), (v & 0x01, 'SI')])),
                'W4 0x%02X' % v, 'W4'])
        elif idx == 4:
            self._ann(ss, es, ANN_WRITE, [
                'W5 0x%02X: PLLREF=%d DTC=%s' % (v, v >> 7, '75us' if v & 0x40 else '50us'),
                'W5 0x%02X' % v, 'W5'])
            if v & 0x3F:
                self._warn(ss, es, 'W5 bits 5:0 are unused (write 0)', 'W5?')
        else:
            self._warn(ss, es, 'Write past W5 (byte %d)' % (idx + 1), 'LEN?')

    def _finish_write(self, ss_stop, es_stop):
        w = [b[2] for b in self.bytes]
        if not w:
            return
        ss0, es_last = self.bytes[0][0], self.bytes[-1][1]
        self.put(ss0, es_last, self.out_python, ('WRITE', w))
        if len(w) < 5:
            self._warn(ss0, es_last, 'Partial write (%d of 5 bytes): no new tuning cycle' % len(w), 'PART')
            return
        name, fref = _clock(w[4] & 0x80, w[3] & 0x10)
        high_side = bool(w[2] & 0x10)
        pll = ((w[0] & 0x3F) << 8) | w[1]
        mhz = _pll_to_mhz(pll, high_side, fref)
        if fref is None:
            self._warn(ss0, es_last, 'PLLREF=1 with XTAL=1 is not allowed', 'CLK?')
        else:
            self.high_side, self.fref = high_side, fref
        mode = 'search %s from' % ('up' if w[2] & 0x80 else 'down') if w[0] & 0x40 else 'preset'
        if mhz is not None:
            self._ann(ss0, es_last, ANN_STATUS, [
                'Write: %s %.2f MHz (PLL %d, %s injection, %s clock)%s' % (
                    mode, mhz, pll, 'high-side' if high_side else 'low-side', name,
                    ', standby' if w[3] & 0x40 else ''),
                '%s %.2f MHz' % (mode, mhz), '%.1f' % mhz])
        if w[0] & 0x40 and (w[2] >> 5) & 3 == 0:
            self._warn(ss0, es_last, 'Search with SSL=00 (not allowed in search mode)', 'SSL?')
        self._ann(ss_stop, es_stop, ANN_TIMING, [
            'tune_settle_start: complete write starts a tuning cycle', 'tune_settle_start', '▶TUNE'])
        self.write_done = True

    # ---- read block -----------------------------------------------------

    def _read_byte(self, idx, ss, es, v, r):
        if idx == 0:
            self._ann(ss, es, ANN_READ, [
                'R1 0x%02X: RF=%d BLF=%d PLL[13:8]=0x%02X' % (v, v >> 7, (v >> 6) & 1, v & 0x3F),
                'R1 RF=%d BLF=%d' % (v >> 7, (v >> 6) & 1), 'R1'])
            self._ann(ss, es, ANN_STATUS, [
                'Ready flag %s, band limit %s' % ('set' if v & 0x80 else 'clear', 'reached' if v & 0x40 else 'not reached'),
                'RF=%d BLF=%d' % (v >> 7, (v >> 6) & 1), 'RDY' if v & 0x80 else 'BUSY'])
        elif idx == 1:
            pll = ((r[0] & 0x3F) << 8) | v
            mhz = _pll_to_mhz(pll, self.high_side, self.fref)
            self._ann(ss, es, ANN_READ, [
                'R2 0x%02X: PLL[7:0] (PLL word %d = %.2f MHz)' % (v, pll, mhz),
                'R2 %.2f MHz' % mhz, 'R2'])
        elif idx == 2:
            count = v & 0x7F
            khz = count * (4.096 if self.fref == 32768 else 4.0625)
            self._ann(ss, es, ANN_READ, [
                'R3 0x%02X: STEREO=%d IF count 0x%02X (~%.0f kHz)' % (v, v >> 7, count, khz),
                'R3 IF 0x%02X' % count, 'R3'])
            self._ann(ss, es, ANN_STATUS, ['Stereo reception' if v & 0x80 else 'Mono reception',
                                           'STEREO' if v & 0x80 else 'MONO', 'ST' if v & 0x80 else 'MO'])
        elif idx == 3:
            self._ann(ss, es, ANN_READ, [
                'R4 0x%02X: level ADC %d, CI=%d' % (v, v >> 4, (v >> 1) & 7),
                'R4 LEV %d' % (v >> 4), 'R4'])
            if v & 0x0F:
                self._warn(ss, es, 'R4 bits 3:0 (CI, reserved) should read 0', 'CI?')
        elif idx == 4:
            self._ann(ss, es, ANN_READ, ['R5 0x%02X: reserved' % v, 'R5 0x%02X' % v, 'R5'])
            if v:
                self._warn(ss, es, 'R5 should read 0x00', 'R5?')
        else:
            self._warn(ss, es, 'Read past R5 (byte %d)' % (idx + 1), 'LEN?')

    def _finish_read(self):
        r = [b[2] for b in self.bytes]
        if r:
            self.put(self.bytes[0][0], self.bytes[-1][1], self.out_python, ('READ', r))

    # ---- i2c state machine ----------------------------------------------

    def decode(self, ss, es, data):
        ptype, pdata = data

        if ptype in ('START', 'START REPEAT'):
            self.state = 'IDLE'
            self.bytes = []
            self.ss_start = ss

        elif ptype == 'ADDRESS WRITE':
            self.state = 'WRITE' if pdata == ADDR else 'IGNORE'

        elif ptype == 'ADDRESS READ':
            if pdata != ADDR:
                self.state = 'IGNORE'
                return
            self.state = 'READ'
            if self.write_done:
                self._ann(self.ss_start, es, ANN_TIMING, [
                    'tune_settle_done: first status read after a write', 'tune_settle_done', 'TUNE✓'])
                self.write_done = False

        elif ptype == 'DATA WRITE' and self.state == 'WRITE':
            self._write_byte(len(self.bytes), ss, es, pdata, [b[2] for b in self.bytes])
            self.bytes.append((ss, es, pdata))

        elif ptype == 'DATA READ' and self.state == 'READ':
            self._read_byte(len(self.bytes), ss, es, pdata, [b[2] for b in self.bytes])
            self.bytes.append((ss, es, pdata))

        elif ptype == 'STOP':
            if self.state == 'WRITE':
                self._finish_write(ss, es)
            elif self.state == 'READ':
                self._finish_read()
            self.state = 'IDLE'
            self.bytes = []
