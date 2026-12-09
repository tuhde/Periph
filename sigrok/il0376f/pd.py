import sigrokdecode as srd

# BUSY_N pin level that means "busy" (active low); the connection decoder reports raw levels.
_BUSY_LEVEL = 0
_BUSY_WORD = 'BUSY_N low'

# Commands that drive BUSY_N low, from the chip datasheet's BUSY_N description (flag = BUSY_N goes
# low): (note, confirmed, condition). POF, PON and DRF are stated plainly; the temperature sensor
# read (TSC) also drives it. DSP is listed as driving it only "by the description" and the driver
# never sends DSP, so it is not treated as confirmed.
_BUSY_CMDS = {
    0x02: ('POF power off', True, None),
    0x04: ('PON power on', True, None),
    0x11: ('DSP data stop, data complete', False, 'frame'),
    0x12: ('DRF display refresh', True, None),
    0x40: ('TSC temperature sensor', True, None),
}

# Commands accepted while BUSY_N is low (note 5 of the command table).
_BUSY_OK = {0x01, 0x03, 0x04, 0x05, 0x06, 0x51, 0x71}


ANN_COMMAND = 0
ANN_STATUS  = 1
ANN_WARNING = 2

# Number of parameter bytes each command takes; None = variable length (pixel data).
_PARAMS = {
    0x00: 1, 0x01: 4, 0x02: 0, 0x03: 1, 0x04: 0, 0x05: 0, 0x06: 3, 0x10: None, 0x12: 0,
    0x13: None, 0x20: 15, 0x21: 15, 0x22: 15, 0x23: 15, 0x24: 15, 0x25: 15, 0x26: 15, 0x27: 15,
    0x30: 1, 0x41: 1, 0x42: 3, 0x50: 1, 0x60: 1, 0x61: 3, 0x80: 1, 0x82: 1,
}

# Commands whose data bytes are read back from the chip. SDA is bidirectional: the bytes are the
# chip's output only if the probe sits on the shared DIN/DOUT line of a half-duplex wiring
# (DisplayConnection HALF_DUPLEX_*); on a write-only board they are not meaningful.
_READS = {0x11, 0x40, 0x43, 0x51, 0x70, 0x71, 0x81}

# Response length of a read command.
_READ_LEN = {0x11: 1, 0x40: 2, 0x43: 2, 0x51: 1, 0x70: 1, 0x71: 1, 0x81: 1}

_NAMES = {
    0x00: 'Panel setting (PSR)', 0x01: 'Power setting (PWR)', 0x02: 'Power off (POF)',
    0x03: 'Power off sequence setting (PFS)', 0x04: 'Power on (PON)', 0x05: 'Power on measure (PMES)',
    0x06: 'Booster soft start (BTST)',
    0x10: 'Data start transmission 1, black/white/gray plane (DTM1)', 0x11: 'Data stop (DSP)',
    0x12: 'Display refresh (DRF)', 0x13: 'Data start transmission 2, red plane (DTM2)',
    0x20: 'VCOM1 LUT (LUTC1)', 0x21: 'White LUT (LUTW)', 0x22: 'Black LUT (LUTB)',
    0x23: 'Gray1 LUT (LUTG1)', 0x24: 'Gray2 LUT (LUTG2)', 0x25: 'VCOM2 LUT (LUTC2)',
    0x26: 'Red0 LUT (LUTR0)', 0x27: 'Red1 LUT (LUTR1)',
    0x30: 'PLL control (PLL)', 0x40: 'Temperature sensor calibration (TSC)',
    0x41: 'Temperature sensor enable (TSE)', 0x42: 'Temperature sensor write (TSW)',
    0x43: 'Temperature sensor read (TSR)', 0x50: 'VCOM and data interval setting (CDI)',
    0x51: 'Low power detection (LPD)', 0x60: 'TCON setting (TCON)', 0x61: 'Resolution setting (TRES)',
    0x70: 'Revision (REV)', 0x71: 'Get status (FLG)', 0x80: 'Auto measure VCOM (AMV)',
    0x81: 'VCOM value (VV)', 0x82: 'VCOM-DC setting (VDCS)',
}

# Short tag used for the shortest annotation tier.
_SHORT = {
    0x00: 'PSR', 0x01: 'PWR', 0x02: 'POF', 0x03: 'PFS', 0x04: 'PON', 0x05: 'PMES', 0x06: 'BTST',
    0x10: 'DTM1', 0x11: 'DSP', 0x12: 'DRF', 0x13: 'DTM2', 0x20: 'LUTC1', 0x21: 'LUTW', 0x22: 'LUTB',
    0x23: 'LUTG1', 0x24: 'LUTG2', 0x25: 'LUTC2', 0x26: 'LUTR0', 0x27: 'LUTR1', 0x30: 'PLL',
    0x40: 'TSC', 0x41: 'TSE', 0x42: 'TSW', 0x43: 'TSR', 0x50: 'CDI', 0x51: 'LPD', 0x60: 'TCON',
    0x61: 'TRES', 0x70: 'REV', 0x71: 'FLG', 0x80: 'AMV', 0x81: 'VV', 0x82: 'VDCS',
}

_MAX_RES = (200, 300)

_PSR_RES = ('94 x 230', '94 x 252', '128 x 296', '200 x 300')

# PLL frame rate in Hz, [M - 1][N - 1] (power-on M = 5, N = 2 = 50 Hz).
_PLL = (
    (20, 10, 7, 5, 4, 3, 3),
    (39, 20, 13, 10, 8, 7, 6),
    (59, 29, 20, 15, 12, 10, 8),
    (78, 39, 26, 20, 16, 13, 11),
    (98, 50, 33, 24, 20, 16, 14),
    (117, 59, 39, 29, 23, 20, 17),
    (137, 68, 46, 34, 27, 23, 20),
)

# LUT level select (D7:D6) per LUT kind.
_LVL_VCOM1 = ('VCM_DC', 'VCM_DC+15V', 'VCM_DC-15V', 'float')
_LVL_VCOM2 = ('VCM_DC', 'VSH(red)+VCM_DC', 'VSL(red)+VCM_DC', 'float')
_LVL_SRC = ('0V', 'VSH', 'VSL', 'float')
_LVL_RED = ('0V', 'VSH(red)', 'VSL(red)', 'float')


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


def _vdp(c):
    """VDPS / VDNS magnitude: 2.4 V + 0.2 V per step, 0x00..0x1C (8.0 V at 0x1C)."""
    return 2.4 + min(c, 0x1C) * 0.2


def _vcom(c):
    """VV / VDCS: -0.1 V per step, 6-bit code."""
    return -0.1 * c


def _volts(v):
    return 'n/a' if v is None else '%.2f V' % v


def _temp(b0, b1):
    """External LM75 reading D[10:0] / 8 in degrees Celsius."""
    v = ((b0 << 8) | b1) >> 5
    if v > 1023:
        v -= 2048
    return v / 8.0


def _want_ok(want, n):
    """True when n parameter bytes satisfy a _PARAMS entry (int, tuple of ints, or None = any)."""
    if want is None:
        return True
    return n in want if isinstance(want, tuple) else n == want


def _lut_text(cmd, p):
    """Five phases of 3 bytes: two {level[7:6], frames[5:0]} bytes and a repeat count."""
    if cmd == 0x20:
        levels = _LVL_VCOM1
    elif cmd == 0x25:
        levels = _LVL_VCOM2
    elif cmd in (0x26, 0x27):
        levels = _LVL_RED
    else:
        levels = _LVL_SRC
    out = []
    for i in range(0, min(len(p), 15) // 3 * 3, 3):
        out.append('%s x%d, %s x%d, repeat %d' % (levels[p[i] >> 6], p[i] & 0x3F,
                                                 levels[p[i + 1] >> 6], p[i + 1] & 0x3F, p[i + 2]))
    return '; '.join('P%d: %s' % (k + 1, t) for k, t in enumerate(out))


def _describe_read(cmd, p):
    """Decode the bytes clocked out by the chip after a read command (half-duplex wiring)."""
    n = len(p)
    if not n:
        return 'read'
    if cmd == 0x71:
        b = p[0]
        s = ('BUSY_N=%d POF=%d PON=%d data_flag=%d I2C_BUSYN=%d I2C_ERR=%d' %
             (b & 1, (b >> 1) & 1, (b >> 2) & 1, (b >> 3) & 1, (b >> 4) & 1, (b >> 5) & 1))
    elif cmd == 0x40:
        s = 'TS[3:0]=%d' % (p[0] & 0x0F)
        if n >= 2:
            s += ', external %.1f C' % _temp(p[0], p[1])
    elif cmd == 0x51:
        s = 'LPD=%d (1 = normal, 0 = VDD < 2.5 V)' % (p[0] & 1)
    elif cmd == 0x70:
        s = 'REV=0x%02X' % p[0]
    elif cmd == 0x81:
        s = 'VCOM=' + _volts(_vcom(p[0] & 0x3F))
    elif cmd == 0x11:
        s = 'data_flag=%d' % (p[0] >> 7)
    else:
        s = _hex(p)
    return 'read: ' + s + ' [SDA = chip output; meaningful only on a shared DIN/DOUT probe]'


def _hex(bs, limit=8):
    s = ' '.join('%02X' % b for b in bs[:limit])
    return s + (' ...(%d)' % len(bs) if len(bs) > limit else '')


class Decoder(srd.Decoder):
    api_version = 3
    id = 'il0376f'
    name = 'IL0376F'
    longname = 'UltraChip IL0376F e-paper controller'
    desc = ('Decode the command stream of an IL0376F black/white/red EPD controller '
            '(up to 200 x 300) from the `display_spi` connection decoder.')
    license = 'gplv2+'
    inputs = ['display_spi']
    outputs = ['il0376f']
    tags = ['Display', 'IC']

    annotations = (
        ('command', 'Command'),
        ('status',  'Status'),
        ('warning', 'Warning'),
    )
    annotation_rows = (
        ('data',     'Data',     (ANN_COMMAND,)),
        ('status',   'Status',   (ANN_STATUS,)),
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
        super().put(ss, es, out, data)

    def __init__(self):
        self.reset()

    def reset(self):
        self.samplerate = None
        self.cs_active = False
        self.cmd = None           # current command byte
        self.cmd_ss = None
        self.cmd_es = None
        self.params = bytearray()
        self.busy_ss = None       # start of the current BUSY_N-low span
        self.busy_since = None        # sample BUSY last became active
        self.busy_until = None        # sample it was released (None while active)
        self.busy_wired = False       # a BUSY packet was seen (channel probed)
        self.busy_checked = False     # expected-BUSY check done for the current command
        self.plane_full = {}          # {0x10: True} once a whole plane was written
        self.res_ss = None
        self.res = _MAX_RES          # (width, height), from TRES
        self.ddx = 1                  # CDI.DDX, power-on 1 (CDI POR 0x17)
        self.cdi_written = False

    def metadata(self, key, value):
        if key == srd.SRD_CONF_SAMPLERATE:
            self.samplerate = value

    def start(self):
        self.out_ann = self.register(srd.OUTPUT_ANN)
        self.out_python = self.register(srd.OUTPUT_PYTHON)

    # ---- helpers ---------------------------------------------------------------------

    def _dur(self, samples):
        if not self.samplerate:
            return '%d samples' % samples
        t = samples / float(self.samplerate)
        if t >= 1.0:
            return '%.2f s' % t
        if t >= 1e-3:
            return '%.2f ms' % (t * 1e3)
        return '%.1f us' % (t * 1e6)

    def _warn(self, ss, es, text, tag):
        self.put(ss, es, self.out_ann, [ANN_WARNING, [text, tag]])

    def _frame_bytes(self, cmd):
        """Number of bytes one plane write should carry (DTM1: 2 bpp, DTM2: 1 bpp)."""
        if cmd == 0x10:
            return ((self.res[0] + 3) // 4) * self.res[1]
        return ((self.res[0] + 7) // 8) * self.res[1]

    def _describe(self, cmd, p):
        """Return (long text, short tag) for a command with its parameter bytes."""
        name = _NAMES.get(cmd, 'Unknown command 0x%02X' % cmd)
        short = _SHORT.get(cmd, '0x%02X' % cmd)
        args = ''
        n = len(p)
        if cmd == 0x00 and n >= 1:
            args = '%s, %s, gate scan %s, source shift %s, DC-DC %s%s' % (
                _PSR_RES[p[0] >> 6], 'K/W only (LUT1)' if p[0] & 0x10 else 'K/W/Red (LUT1 + LUT2)',
                'up' if p[0] & 0x08 else 'down', 'right' if p[0] & 0x04 else 'left',
                'on' if p[0] & 0x02 else 'off', '' if p[0] & 0x01 else ', SOFT RESET')
        elif cmd == 0x01 and n >= 4:
            vgh = 20 - (p[1] & 3)
            args = ('RVSHLS=%d, source %s, gate %s, VGH=%d V, VGL=-%.1f V, VDPS=%s, VDNS=-%s' % (
                        (p[0] >> 2) & 3, 'internal' if p[0] & 2 else 'external',
                        'internal' if p[0] & 1 else 'external', vgh, vgh - 0.7,
                        _volts(_vdp(p[2] & 0x1F)), _volts(_vdp(p[3] & 0x1F))))
        elif cmd == 0x03 and n >= 1:
            args = 'VDPS/VDNS off interval %d frame(s)' % (((p[0] >> 4) & 3) + 1)
        elif cmd == 0x06 and n >= 3:
            args = ('A: period %d ms, strength %d, off time code %d; B: period %d ms, strength %d, '
                    'off time code %d; C: strength %d, off time code %d' % (
                        10 * (((p[0] >> 5) & 3) + 1), ((p[0] >> 3) & 3) + 1, p[0] & 7,
                        10 * (((p[1] >> 5) & 3) + 1), ((p[1] >> 3) & 3) + 1, p[1] & 7,
                        ((p[2] >> 3) & 3) + 1, p[2] & 7))
        elif cmd in (0x10, 0x13):
            if cmd == 0x10:
                plane = ('black/white/gray, 2 bpp (%s)' %
                         ('00=black 01=Gray1 10=Gray2 11=white' if self.ddx else '00=white ... 11=black'))
            else:
                plane = 'red, 1 bpp (%s)' % ('1 = Red1' if self.ddx else '0 = Red1')
            if n and len(set(p)) == 1:
                content = ', all 0x%02X' % p[0]
            elif n:
                content = ', %d distinct values' % len(set(p))
            else:
                content = ''
            note = ('' if self.cdi_written else
                    ' [CDI not written: DDX=%d is the power-on value]' % self.ddx)
            args = '%s plane, %d bytes (full frame %d)%s%s' % (plane, n, self._frame_bytes(cmd), content, note)
        elif 0x20 <= cmd <= 0x27:
            args = '%d byte(s): %s' % (n, _lut_text(cmd, p)) if n else '0 bytes'
        elif cmd == 0x30 and n >= 1:
            m, nn = (p[0] >> 3) & 7, p[0] & 7
            rate = _PLL[m - 1][nn - 1] if 1 <= m <= 7 and 1 <= nn <= 7 else None
            args = 'M=%d N=%d%s' % (m, nn, ' = %d Hz' % rate if rate else ' (outside the table)')
            if p[0] == 0x2A:
                args += ' (power-on)'
        elif cmd == 0x41 and n >= 1:
            args = '%s sensor' % ('external (internal disabled)' if p[0] & 0x80 else 'internal')
        elif cmd == 0x42 and n >= 3:
            args = 'attr=0x%02X msb=0x%02X lsb=0x%02X' % (p[0], p[1], p[2])
        elif cmd == 0x50 and n >= 1:
            args = 'border %s, DDX=%d interval=%d hsync' % (
                'floating' if p[0] & 0x20 else 'driven', (p[0] >> 4) & 1, 17 - (p[0] & 0xF))
        elif cmd == 0x60 and n >= 1:
            args = 'S2G=%d G2S=%d (x 500 ns)' % (4 + 4 * (p[0] >> 4), 4 + 4 * (p[0] & 0xF))
        elif cmd == 0x61 and n >= 3:
            args = '%d x %d' % (p[0] & 0xFE, ((p[1] & 1) << 8) | p[2])
        elif cmd == 0x80 and n >= 1:
            args = 'time=%d s, AMV=%d AMVE=%d' % ((3, 5, 8, 10)[(p[0] >> 4) & 3], (p[0] >> 1) & 1, p[0] & 1)
        elif cmd == 0x82 and n >= 1:
            args = 'VCOM_DC=%s' % _volts(_vcom(p[0] & 0x3F))
        elif cmd in _READS:
            args = _describe_read(cmd, p)
        elif n:
            args = _hex(p)
        text = '0x%02X %s' % (cmd, name)
        if args:
            text += ': ' + args
        return text, short

    # ---- command/byte handling --------------------------------------------------------

    def _finish_command(self):
        if self.cmd is None:
            return
        cmd, p = self.cmd, bytes(self.params)
        text, short = self._describe(cmd, p)
        self.put(self.cmd_ss, self.cmd_es, self.out_ann, [ANN_COMMAND, [text, '0x%02X %s' % (cmd, short), short]])
        self.put(self.cmd_ss, self.cmd_es, self.out_python, ('COMMAND', (cmd, p)))

        # Plausibility checks
        want = _PARAMS.get(cmd, 'unknown')
        if cmd in _READS:
            pass
        elif want == 'unknown':
            self._warn(self.cmd_ss, self.cmd_es, 'Unknown IL0376F command 0x%02X' % cmd, 'CMD?')
        elif not _want_ok(want, len(p)):
            exp = ' or '.join(str(w) for w in want) if isinstance(want, tuple) else want
            self._warn(self.cmd_ss, self.cmd_es,
                       'Command 0x%02X has %d parameter byte(s), expected %s' % (cmd, len(p), exp), 'PARAM?')
        if cmd in (0x10, 0x13) and len(p) > self._frame_bytes(cmd):
            self._warn(self.cmd_ss, self.cmd_es,
                       'Pixel write of %d bytes exceeds the %d-byte frame' % (len(p), self._frame_bytes(cmd)), 'SIZE?')

        # Track resolution and CDI for later pixel writes
        if cmd == 0x61 and len(p) >= 3:
            self.res = (p[0] & 0xFE, ((p[1] & 1) << 8) | p[2])
        if cmd == 0x50 and p:
            self.ddx = (p[0] >> 4) & 1
            self.cdi_written = True
        if cmd == 0x10:
            self.plane_full[cmd] = len(p) >= self._frame_bytes(cmd)
        elif cmd == 0x12:
            self.plane_full = {}
        self.cmd = None
        self.params = bytearray()

    # ---- expected-BUSY check ---------------------------------------------------------------

    def _busy_expected(self, cmd, p):
        """(note, confirmed) when the datasheet says this command (with these parameters) drives
        BUSY, else None."""
        entry = _BUSY_CMDS.get(cmd)
        if entry is None:
            return None
        note, confirmed, cond = entry
        if cond and not self._busy_cond(cond, p):
            return None
        return note, confirmed

    def _busy_complete(self, cmd, p):
        """True once the command and all parameter bytes that decide its BUSY behaviour arrived."""
        if cmd in _READS:
            return True                     # a read is complete after the command byte
        want = _PARAMS.get(cmd, 'unknown')
        if want is None or want == 'unknown':
            return True
        need = min(want) if isinstance(want, tuple) else want
        return len(p) >= need

    def _check_busy_at_cs(self, ss):
        """BUSY must already be active at the CS# rising edge that completes a command which the
        datasheet says drives BUSY."""
        if self.cmd is None or self.busy_checked or not self.busy_wired:
            return
        cmd, p = self.cmd, bytes(self.params)
        if not self._busy_complete(cmd, p):
            return
        self.busy_checked = True
        exp = self._busy_expected(cmd, p)
        if exp and self.busy_ss is None:
            note, confirmed = exp
            self._warn(self.cmd_ss, ss, 'Command 0x%02X (%s) should drive %s by the CS# rising edge '
                       'that ends it, but it was not active%s' % (
                           cmd, note, _BUSY_WORD,
                           '' if confirmed else ' (only the chip datasheet lists this command)'),
                       'NOBUSY' if confirmed else 'NOBUSY?')

    def _busy_cond(self, cond, p):
        if cond == 'frame':        # DSP starts the refresh only once the whole black/white plane was received
            return bool(self.plane_full.get(0x10))
        return True


    def _busy_at(self, ref):
        """True when BUSY was active at sample `ref`. Judged by timestamps, not by packet order: a
        command must be compared with the BUSY state when it *started* (CS# active), never with the
        BUSY the command itself causes at or just after its last clock edge."""
        return (self.busy_since is not None and self.busy_since <= ref and
                (self.busy_until is None or self.busy_until > ref))

    def _byte_done(self, ss, es, value, dc):
        if dc == 0:
            self._finish_command()
            self.busy_checked = False
            self.cmd = value
            self.cmd_ss = ss
            self.cmd_es = es
            self.params = bytearray()
            if self._busy_at(ss) and value not in _BUSY_OK:
                self._warn(ss, es, 'Command 0x%02X sent while BUSY_N is low' % value, 'BUSY!')
        else:
            if self.cmd is None:
                self._warn(ss, es, 'Data byte 0x%02X without a preceding command' % value, 'NOCMD')
                return
            self.params.append(value)
            self.cmd_es = es

    # ---- packets from display_spi ----------------------------------------------------------

    def decode(self, ss, es, data):
        kind, value = data

        if kind == 'BYTE':
            dc, mosi, miso = value
            # After a read command the chip drives the data line: prefer the separately probed
            # DOUT value when the connection decoder has one, else the (shared) DIN line.
            byte = miso if (dc == 1 and self.cmd in _READS and miso is not None) else mosi
            self._byte_done(ss, es, byte, dc)

        elif kind == 'CS':
            self.cs_active = bool(value)
            if not self.cs_active:
                self._check_busy_at_cs(ss)
            # Flush on release only when the command takes no parameters (or is unknown); reads
            # and commands with parameters are flushed by the next command byte or by IDLE, so
            # that extra bytes are still attributed to them (an over-long write is PARAM?).
            if not self.cs_active and self.cmd is not None and self.cmd not in _READS:
                want = _PARAMS.get(self.cmd, 'unknown')
                if want == 'unknown' or want == 0:
                    self._finish_command()
            if (not self.cs_active and self.cmd is not None and self.cmd in _READS and
                    _READ_LEN.get(self.cmd) is not None and
                    len(self.params) >= _READ_LEN[self.cmd]):
                self._finish_command()

        elif kind == 'IDLE':
            # Variable-length commands (pixel data, ROTP, REV) have no end marker.
            self._finish_command()

        elif kind == 'BUSY':
            self.busy_wired = True
            if value == _BUSY_LEVEL:
                self.busy_since = ss
                self.busy_until = None
                self.busy_ss = ss
            elif self.busy_ss is not None:
                self.busy_until = ss
                d = ss - self.busy_ss
                self.put(self.busy_ss, ss, self.out_ann,
                         [ANN_STATUS, ['Busy for ' + self._dur(d), 'Busy ' + self._dur(d), 'Busy']])
                self.busy_ss = None

        elif kind == 'RESET':
            if value:
                self.res_ss = ss
            elif self.res_ss is not None:
                d = ss - self.res_ss
                self.put(self.res_ss, ss, self.out_ann,
                         [ANN_STATUS, ['RES# low for ' + self._dur(d), 'RES# ' + self._dur(d), 'RES#']])
                self.res_ss = None
