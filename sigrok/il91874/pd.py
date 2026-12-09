import sigrokdecode as srd

# BUSY_N pin level that means "busy" (active low); the connection decoder reports raw levels.
_BUSY_LEVEL = 0
_BUSY_WORD = 'BUSY_N low'

# Commands that drive BUSY_N low, from the chip datasheet's "BUSY_N Signal" table (flag = BUSY_N
# goes low): (note, confirmed, condition). The IL91874 has a single datasheet that lists every one
# of them, so all are treated as confirmed. There is no AUTO and no soft-reset BUSY note.
_BUSY_CMDS = {
    0x02: ('POF power off', True, None),
    0x04: ('PON power on', True, None),
    0x05: ('PMES power-on measure', True, None),
    0x07: ('DSLP deep sleep', True, None),
    0x11: ('DSP data stop, data complete', True, 'frame'),
    0x12: ('DRF display refresh', True, None),
    0x16: ('PDRF partial display refresh', True, None),
    0x40: ('TSC temperature sensor', True, None),
    0x51: ('LPD low power detection', True, None),
    0x80: ('AMV auto measure VCOM, AMVE = 1', True, 'amve'),
    0xA1: ('APG active programming', True, None),
}


ANN_COMMAND = 0
ANN_STATUS  = 1
ANN_WARNING = 2

# Number of parameter bytes each command takes; None = variable length (pixel data).
_PARAMS = {
    0x00: 1, 0x01: 5, 0x02: 0, 0x03: 1, 0x04: 0, 0x05: 0, 0x06: 3, 0x07: 1, 0x10: None, 0x12: 0,
    0x13: None, 0x14: None, 0x15: None, 0x16: 8, 0x20: None, 0x21: None, 0x22: None, 0x23: None, 0x24: None,
    0x30: 1, 0x41: 1, 0x42: 3, 0x50: 1, 0x60: 1, 0x61: 4, 0x62: 4,
    0x80: 1, 0x82: 1, 0xA0: 1, 0xA1: 0, 0xE0: 1, 0xE3: 1, 0xE5: 1,
}

# Commands whose data bytes are read back from the chip. SDA is bidirectional: the bytes are the
# chip's output only if the probe sits on the shared DIN/DOUT line of a half-duplex wiring
# (DisplayConnection HALF_DUPLEX_*); on a write-only board they are not meaningful.
_READS = {0x11, 0x40, 0x43, 0x51, 0x70, 0x71, 0x81, 0xA2}

# Response length of a read command; absent = variable (ROTP is open-ended) and the next command
# byte ends it.
_READ_LEN = {0x11: 1, 0x40: 2, 0x43: 2, 0x51: 1, 0x70: 1, 0x71: 1, 0x81: 1}

_NAMES = {
    0x00: 'Panel setting (PSR)', 0x01: 'Power setting (PWR)', 0x02: 'Power off (POF)',
    0x03: 'Power off sequence setting (PFS)', 0x04: 'Power on (PON)', 0x05: 'Power on measure (PMES)',
    0x06: 'Booster soft start (BTST)', 0x07: 'Deep sleep (DSLP)',
    0x10: 'Data start transmission 1, OLD / B/W (DTM1)', 0x11: 'Data stop (DSP)', 0x12: 'Display refresh (DRF)',
    0x13: 'Data start transmission 2, NEW / red (DTM2)',
    0x14: 'Partial data start 1 (PDTM1)', 0x15: 'Partial data start 2 (PDTM2)',
    0x16: 'Partial display refresh (PDRF)', 0x30: 'Oscillator control (OSC)',
    0x40: 'Temperature sensor calibration (TSC)', 0x41: 'Temperature sensor select (TSE)',
    0x42: 'Temperature sensor write (TSW)', 0x43: 'Temperature sensor read (TSR)',
    0x50: 'VCOM and data interval setting (CDI)', 0x51: 'Low power detection (LPD)',
    0x60: 'TCON setting (TCON)', 0x61: 'Resolution setting (TRES)', 0x62: 'Source & gate start (TSGS)',
    0x70: 'Revision (REV)', 0x71: 'Get status (FLG)', 0x80: 'Auto measure VCOM (AMV)',
    0x81: 'VCOM value (VV)', 0x82: 'VCOM-DC setting (VDCS)', 0xA0: 'Program mode (PGM)',
    0xA1: 'Active program (APG)', 0xA2: 'Read OTP (ROTP)', 0xE0: 'Cascade setting (CCSET)',
    0xE3: 'Power saving (PWS)', 0xE5: 'Force temperature (TSSET)',
}

# Short tag used for the shortest annotation tier.
_SHORT = {
    0x00: 'PSR', 0x01: 'PWR', 0x02: 'POF', 0x03: 'PFS', 0x04: 'PON', 0x05: 'PMES', 0x06: 'BTST',
    0x07: 'DSLP', 0x10: 'DTM1', 0x11: 'DSP', 0x12: 'DRF', 0x13: 'DTM2', 0x14: 'PDTM1', 0x15: 'PDTM2', 0x16: 'PDRF', 0x30: 'OSC', 0x40: 'TSC',
    0x41: 'TSE', 0x42: 'TSW', 0x43: 'TSR', 0x50: 'CDI', 0x51: 'LPD', 0x60: 'TCON', 0x61: 'TRES',
    0x62: 'TSGS', 0x70: 'REV', 0x71: 'FLG', 0x80: 'AMV', 0x81: 'VV', 0x82: 'VDCS', 0xA0: 'PGM', 0xA1: 'APG', 0xA2: 'ROTP', 0xE0: 'CCSET',
    0xE3: 'PWS', 0xE5: 'TSSET',
}
_NAMES.update({
    0x20: 'VCOM LUT (LUTC, undocumented)', 0x21: 'W2W LUT (LUTWW, undocumented)',
    0x22: 'K2W LUT (LUTKW/LUTR, undocumented)', 0x23: 'W2K LUT (LUTWK/LUTW, undocumented)',
    0x24: 'K2K LUT (LUTKK/LUTK, undocumented)',
})
_SHORT.update({
    0x20: 'LUTC', 0x21: 'LUTWW', 0x22: 'LUTKW', 0x23: 'LUTWK', 0x24: 'LUTKK',
})

_MAX_RES = (320, 300)

# The first FLG read after BUSY_N falls must be later than this (DRF description: "> 200 us").
_FLG_HOLDOFF_S = 200e-6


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


def _vd(c):
    """VDH / VDHR / VDL magnitude: 2.4 V + 0.2 V per step, 0x00..0x2B (higher codes = 11.0 V)."""
    return 2.4 + min(c, 0x2B) * 0.2


def _vcom(c):
    """VV / VDCS: -0.10 V - 0.05 V per step, 6-bit code (the VDCS table ends at 0x3A = -3.00 V)."""
    return -0.10 - c * 0.05


def _volts(v):
    return 'n/a' if v is None else '%.2f V' % v


def _signed(b):
    return b - 256 if b >= 128 else b


def _want_ok(want, n):
    """True when n parameter bytes satisfy a _PARAMS entry (int, tuple of ints, or None = any)."""
    if want is None:
        return True
    return n in want if isinstance(want, tuple) else n == want


def _vg(code):
    """PWR VGHL_LV[1:0] -> gate voltage magnitude: 00 = 16 V ... 11 = 13 V."""
    return 16 - (code & 3)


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
        s = '%+d C' % _signed(p[0]) + (' (D[2:0]=%d)' % (p[1] >> 5) if n >= 2 else '')
    elif cmd == 0x51:
        s = 'LPD=%d (1 = normal)' % (p[0] & 1)
    elif cmd == 0x70:
        s = 'LUT_REV=0x%02X' % p[0]
    elif cmd == 0x81:
        s = 'VCOM=' + _volts(_vcom(p[0] & 0x3F))
    elif cmd == 0x11:
        s = 'data_flag=%d' % (p[0] >> 7)
    elif cmd == 0xA2:
        s = '%d byte(s), first is dummy: %s' % (n, _hex(p))
    else:
        s = _hex(p)
    return 'read: ' + s + ' [SDA = chip output; meaningful only on a shared DIN/DOUT probe]'


def _hex(bs, limit=8):
    s = ' '.join('%02X' % b for b in bs[:limit])
    return s + (' ...(%d)' % len(bs) if len(bs) > limit else '')


def _col9(hi, lo, mask=0xF8):
    """9-bit value sent as bit 8 in one byte and the masked low bits in the next."""
    return ((hi & 1) << 8) | (lo & mask)


_PFS_MS = (5, 10, 20, 40)


class Decoder(srd.Decoder):
    api_version = 3
    id = 'il91874'
    name = 'IL91874'
    longname = 'UltraChip IL91874 e-paper controller'
    desc = ('Decode the command stream of an IL91874 black/white EPD controller '
            '(up to 320 x 300) from the `display_spi` connection decoder.')
    license = 'gplv2+'
    inputs = ['display_spi']
    outputs = ['il91874']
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
        self.plane_full = {}          # {0x10/0x13: True} once a whole plane was written
        self.res_ss = None
        self.res = _MAX_RES          # (width, height), from TRES (PSR.RES default 320 x 300)
        self.ddx = 1                  # CDI.DDX[1:0], power-on 01 (CDI POR 0xD7)
        self.cdi_written = False
        self.bw_mode = True           # PSR.BWR: 1 = B/W (DTM1 = OLD, DTM2 = NEW), 0 = B/W/red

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

    def _frame_bytes(self):
        """Number of bytes one plane write should carry in the current mode."""
        return ((self.res[0] + 7) // 8) * self.res[1]

    def _window_bytes(self, p):
        """Data bytes a PDTM1/PDTM2 window of parameter bytes p[:8] should carry."""
        w = _col9(p[4], p[5])
        return ((w + 7) // 8) * (((p[6] & 1) << 8) | p[7])

    def _window_text(self, p):
        return 'window X %d, Y %d, W %d, L %d' % (
            _col9(p[0] & 1, p[1]), ((p[2] & 1) << 8) | p[3], _col9(p[4], p[5]), ((p[6] & 1) << 8) | p[7])

    def _describe(self, cmd, p):
        """Return (long text, short tag) for a command with its parameter bytes."""
        name = _NAMES.get(cmd, 'Unknown command 0x%02X' % cmd)
        short = _SHORT.get(cmd, '0x%02X' % cmd)
        args = ''
        n = len(p)
        if cmd == 0x00 and n >= 1:
            args = '%s, LUT from %s, %s, gate scan %s, source shift %s, booster %s%s' % (
                ('320 x 300', '300 x 200', '296 x 160', '296 x 128')[p[0] >> 6],
                'register' if p[0] & 0x20 else 'OTP',
                'B/W only' if p[0] & 0x10 else 'B/W/red', 'up' if p[0] & 0x08 else 'down',
                'right' if p[0] & 0x04 else 'left', 'on' if p[0] & 0x02 else 'off',
                '' if p[0] & 0x01 else ', SOFT RESET')
        elif cmd == 0x01 and n >= 5:
            args = ('source %s, gate %s, VCOM_HV=%d, VGH=%d V, VSH=%s, VSL=-%s, VSHR=%s%s' % (
                        'internal' if p[0] & 2 else 'external', 'internal' if p[0] & 1 else 'external',
                        (p[1] >> 2) & 1, _vg(p[1] & 3), _volts(_vd(p[2] & 0x3F)),
                        _volts(_vd(p[3] & 0x3F)), _volts(_vd(p[4] & 0x3F)),
                        ' (negative)' if p[4] & 0x40 else ''))
        elif cmd == 0x03 and n >= 1:
            args = 'off delay VSH %d ms, VSL %d ms, VSHR %d ms' % (
                _PFS_MS[(p[0] >> 4) & 3], _PFS_MS[(p[0] >> 2) & 3], _PFS_MS[p[0] & 3])
        elif cmd == 0x06 and n >= 3:
            args = 'phaseA=0x%02X phaseB=0x%02X phaseC=0x%02X' % (p[0], p[1], p[2])
        elif cmd == 0x07 and n >= 1:
            args = 'check code OK' if p[0] == 0xA5 else 'BAD check code 0x%02X (needs 0xA5)' % p[0]
        elif cmd in (0x10, 0x13):
            # Pixel polarity follows CDI.DDX (DDX[0] B/W, DDX[1] red); the power-on value is 01.
            if self.bw_mode:
                plane = '%s (%s)' % ('OLD' if cmd == 0x10 else 'NEW', '1=white' if self.ddx & 1 else '0=white')
            elif cmd == 0x10:
                plane = 'B/W (%s)' % ('1=white' if self.ddx & 1 else '0=white')
            else:
                plane = 'red (%s)' % ('0=red' if self.ddx & 2 else '1=red')
            if n and len(set(p)) == 1:
                content = ', all 0x%02X' % p[0]
            elif n:
                content = ', %d distinct values' % len(set(p))
            else:
                content = ''
            note = ('' if self.cdi_written else
                    ' [CDI not written: DDX=%d%d is the power-on value, OTP may override]' %
                    ((self.ddx >> 1) & 1, self.ddx & 1))
            args = '%s plane, %d bytes (full frame %d)%s%s' % (plane, n, self._frame_bytes(), content, note)
        elif cmd in (0x14, 0x15) and n >= 8:
            plane = 'OLD' if cmd == 0x14 else 'NEW'
            args = '%s, %s, %d data bytes (window %d)' % (self._window_text(p), plane, n - 8, self._window_bytes(p))
        elif cmd == 0x16 and n >= 8:
            args = '%s%s' % (self._window_text(p), ', DFV_EN' if p[0] & 0x80 else '')
        elif cmd in (0x20, 0x21, 0x22, 0x23, 0x24, 0x25):
            args = '%d byte(s) (format undocumented)' % n
        elif cmd == 0x30 and n >= 1:
            args = 'SEL_DIV=%d SEL_F=%d%s' % (p[0] >> 6, p[0] & 0x3F, ' (power-on, 76.29 Hz)' if p[0] == 0x3C else '')
        elif cmd == 0x41 and n >= 1:
            args = '%s sensor, offset %+d C' % ('external' if p[0] & 0x80 else 'internal',
                                               -(p[0] & 7) if p[0] & 8 else p[0] & 7)
        elif cmd == 0x42 and n >= 3:
            args = 'attr=0x%02X msb=0x%02X lsb=0x%02X' % (p[0], p[1], p[2])
        elif cmd == 0x50 and n >= 1:
            args = 'VBD=%d DDX=%d interval=%d hsync' % (p[0] >> 6, (p[0] >> 4) & 3, 17 - (p[0] & 0xF))
        elif cmd == 0x60 and n >= 1:
            args = 'S2G=%d G2S=%d (x 667 ns)' % (4 + 4 * (p[0] >> 4), 4 + 4 * (p[0] & 0xF))
        elif cmd == 0x61 and n >= 4:
            args = '%d x %d' % (_col9(p[0], p[1], 0xFE), ((p[2] & 1) << 8) | p[3])
        elif cmd == 0x62 and n >= 4:
            args = 'first source %d, first gate %d%s' % (((p[0] & 1) << 8) | p[1], ((p[2] & 1) << 8) | p[3],
                                                     ', cascade type 2' if p[2] & 0x10 else '')
        elif cmd == 0x80 and n >= 1:
            args = 'time=%d s, XON=%d AMVS=%d AMV=%d AMVE=%d' % (
                (3, 5, 8, 10)[(p[0] >> 4) & 3], (p[0] >> 3) & 1, (p[0] >> 2) & 1, (p[0] >> 1) & 1, p[0] & 1)
        elif cmd == 0x82 and n >= 1:
            args = 'VCOM_DC=%s' % _volts(_vcom(p[0] & 0x3F))
        elif cmd == 0xA0 and n >= 1:
            args = 'check code OK' if p[0] == 0xA5 else 'BAD check code 0x%02X (needs 0xA5)' % p[0]
        elif cmd == 0xE0 and n >= 1:
            args = 'CCEN=%d TSFIX=%d' % (p[0] & 1, (p[0] >> 1) & 1)
        elif cmd == 0xE3 and n >= 1:
            args = 'VCOM_W=%d SD_W=%d' % (p[0] >> 4, p[0] & 0xF)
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
            self._warn(self.cmd_ss, self.cmd_es, 'Unknown IL91874 command 0x%02X' % cmd, 'CMD?')
        elif not _want_ok(want, len(p)):
            exp = ' or '.join(str(w) for w in want) if isinstance(want, tuple) else want
            self._warn(self.cmd_ss, self.cmd_es,
                       'Command 0x%02X has %d parameter byte(s), expected %s' % (cmd, len(p), exp), 'PARAM?')
        if cmd in (0x10, 0x13) and len(p) > self._frame_bytes():
            self._warn(self.cmd_ss, self.cmd_es,
                       'Pixel write of %d bytes exceeds the %d-byte frame' % (len(p), self._frame_bytes()), 'SIZE?')
        if cmd in (0x14, 0x15) and len(p) >= 8 and len(p) - 8 > self._window_bytes(p):
            self._warn(self.cmd_ss, self.cmd_es,
                       'Partial write of %d bytes exceeds the %d-byte window' % (len(p) - 8, self._window_bytes(p)), 'SIZE?')
        if cmd in (0x14, 0x15) and len(p) < 8:
            self._warn(self.cmd_ss, self.cmd_es, 'Command 0x%02X needs 8 window bytes, got %d' % (cmd, len(p)), 'PARAM?')
        if cmd in (0x07, 0xA0) and p and p[0] != 0xA5:
            self._warn(self.cmd_ss, self.cmd_es, 'Check code must be 0xA5', 'CHK?')

        # Track resolution / partial window for later pixel writes
        if cmd == 0x61 and len(p) >= 4:
            self.res = (_col9(p[0], p[1], 0xFE), ((p[2] & 1) << 8) | p[3])

        if cmd == 0x00 and p:
            self.bw_mode = bool(p[0] & 0x10)
        if cmd == 0x50 and p:
            self.ddx = (p[0] >> 4) & 3
            self.cdi_written = True
        if cmd in (0x10, 0x13):
            self.plane_full[cmd] = len(p) >= self._frame_bytes()
        elif cmd in (0x12, 0x16):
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
        if cond == 'amve':
            return bool(p) and bool(p[0] & 1)
        if cond == 'frame':        # DSP starts the refresh only once both planes were received
            return all(self.plane_full.get(c) for c in (0x10, 0x13))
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
            if self._busy_at(ss):
                if value == 0x71:
                    if self.samplerate and (ss - self.busy_since) / float(self.samplerate) < _FLG_HOLDOFF_S:
                        self._warn(ss, es, 'FLG (0x71) %s after BUSY_N fell, datasheet requires > 200 us' %
                                   self._dur(ss - self.busy_since), 'FLG<200us')
                elif value not in (0x70, 0x81):    # REV and VV are also accepted while busy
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
