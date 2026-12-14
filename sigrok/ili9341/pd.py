import sigrokdecode as srd

ANN_COMMAND = 0
ANN_PIXELS  = 1
ANN_STATUS  = 2
ANN_TIMING  = 3
ANN_WARNING = 4

RAM_COLUMNS = 240
RAM_ROWS = 320

_PIXEL_COMMANDS = (0x2C, 0x3C)          # RAMWR, WRMEMC: an open-ended run of data bytes

# Command byte -> (name, number of parameter bytes; None = not checked).
_CMDS = {
    0x00: ('NOP', 0), 0x01: ('SWRESET', 0),
    0x04: ('RDDIDIF', None), 0x09: ('RDDST', None), 0x0A: ('RDDPM', None), 0x0B: ('RDDMADCTL', None),
    0x0C: ('RDDCOLMOD', None), 0x0D: ('RDDIM', None), 0x0E: ('RDDSM', None), 0x0F: ('RDDSDR', None),
    0x10: ('SLPIN', 0), 0x11: ('SLPOUT', 0), 0x12: ('PTLON', 0), 0x13: ('NORON', 0),
    0x20: ('INVOFF', 0), 0x21: ('INVON', 0), 0x26: ('GAMSET', 1), 0x28: ('DISPOFF', 0),
    0x29: ('DISPON', 0), 0x2A: ('CASET', 4), 0x2B: ('RASET', 4), 0x2C: ('RAMWR', None),
    0x2D: ('RGBSET', 128), 0x2E: ('RAMRD', None), 0x30: ('PTLAR', 4), 0x33: ('VSCRDEF', 6),
    0x34: ('TEOFF', 0), 0x35: ('TEON', 1), 0x36: ('MADCTL', 1), 0x37: ('VSCSAD', 2),
    0x38: ('IDMOFF', 0), 0x39: ('IDMON', 0), 0x3A: ('COLMOD', 1), 0x3C: ('WRMEMC', None),
    0x3E: ('RDMEMC', None), 0x44: ('STE', 2), 0x45: ('GSCAN', None), 0x51: ('WRDISBV', 1),
    0x52: ('RDDISBV', None), 0x53: ('WRCTRLD', 1), 0x54: ('RDCTRLD', None), 0x55: ('WRCABC', 1),
    0x56: ('RDCABC', None), 0x5E: ('WRCABCMB', 1), 0x5F: ('RDCABCMB', None), 0xB0: ('IFMODE', 1),
    0xB1: ('FRMCTR1', 2), 0xB2: ('FRMCTR2', 2), 0xB3: ('FRMCTR3', 2), 0xB4: ('INVTR', 1),
    0xB5: ('PRCTR', 4), 0xB6: ('DFUNCTR', None), 0xB7: ('ETMOD', 1), 0xB8: ('BKCTL1', 1),
    0xB9: ('BKCTL2', 1), 0xBA: ('BKCTL3', 1), 0xBB: ('BKCTL4', 1), 0xBC: ('BKCTL5', 1),
    0xBE: ('BKCTL7', 1), 0xBF: ('BKCTL8', 1), 0xC0: ('PWCTR1', 1), 0xC1: ('PWCTR2', 1),
    0xC5: ('VMCTR1', 2), 0xC7: ('VMCTR2', 1), 0xCB: ('PWCTRLA', 5), 0xCF: ('PWCTRLB', 3),
    0xD0: ('NVMWR', 2), 0xD1: ('NVMPKEY', 3), 0xD2: ('RDNVM', None), 0xD3: ('RDID4', None),
    0xDA: ('RDID1', None), 0xDB: ('RDID2', None), 0xDC: ('RDID3', None), 0xE0: ('PGAMCTRL', 15),
    0xE1: ('NGAMCTRL', 15), 0xE2: ('DGAMCTRL1', 16), 0xE3: ('DGAMCTRL2', 64), 0xE8: ('DTCTRLA', 3),
    0xEA: ('DTCTRLB', 2), 0xED: ('PWONSEQ', 4), 0xF2: ('EN3GAM', 1), 0xF6: ('IFCTL', 3),
    0xF7: ('PUMPRC', 1),
}

# Status text of the commands that change a state: (long, medium, short).
_STATUS = {
    0x01: ('Software reset: registers at defaults, asleep', 'Reset', 'RST'),
    0x10: ('Sleep mode on', 'Sleep in', 'SLP'),
    0x11: ('Sleep mode off', 'Sleep out', 'WAKE'),
    0x12: ('Partial mode on', 'Partial on', 'PTL'),
    0x13: ('Normal mode: partial and scroll off', 'Normal', 'NOR'),
    0x20: ('Inversion off', 'Inv off', 'INV0'),
    0x21: ('Inversion on', 'Inv on', 'INV1'),
    0x28: ('Display off', 'Disp off', 'OFF'),
    0x29: ('Display on', 'Disp on', 'ON'),
    0x37: ('Scroll start changed', 'Scroll', 'SCR'),
    0x38: ('Idle mode off', 'Idle off', 'IDL0'),
    0x39: ('Idle mode on (8 colours)', 'Idle on', 'IDL1'),
}

# Command byte -> timing check name (see specs/display/ili9341_timing.conf).
_TIMED = {0x01: 'swreset_recovery', 0x11: 'sleep_out', 0x10: 'sleep_in'}

# COLMOD interface pixel format code -> bits per pixel.
_PIXEL_BITS = {5: 16, 6: 18}


def _hex(bs, limit=14):
    s = ' '.join('%02X' % b for b in bs[:limit])
    return s + (' ...(%d)' % len(bs) if len(bs) > limit else '')


def _pair(p, i):
    return (p[i] << 8) | p[i + 1]


class Decoder(srd.Decoder):
    api_version = 3
    id = 'ili9341'
    name = 'ILI9341'
    longname = 'Ilitek ILI9341 colour TFT controller'
    desc = ('Decode the command and pixel stream of an ILI9341 TFT controller (240x320, 4-wire SPI) '
            'from the `display_spi` connection decoder.')
    license = 'gplv2+'
    inputs = ['display_spi']
    outputs = ['ili9341']
    tags = ['Display', 'IC']

    annotations = (
        ('command', 'Command'),
        ('pixels',  'Pixel data'),
        ('status',  'Status'),
        ('timing',  'Timing'),
        ('warning', 'Warning'),
    )
    annotation_rows = (
        ('data',     'Data',     (ANN_COMMAND, ANN_PIXELS)),
        ('status',   'Status',   (ANN_STATUS,)),
        ('timing',   'Timing',   (ANN_TIMING,)),
        ('warnings', 'Warnings', (ANN_WARNING,)),
    )

    def __init__(self):
        self.reset()

    def reset(self):
        self.samplerate = None
        self.res_ss = None
        self.pending = None          # timing check waiting for the next command
        self.asleep = None           # None until a reset or sleep command is seen
        self._defaults()
        self.cmd = None
        self.cmd_ss = None
        self.cmd_es = None
        self.params = bytearray()
        self.stream = None           # memory write interrupted by an idle bus

    def _defaults(self):
        """Register state after a hardware or software reset."""
        self.madctl = 0x00
        self.pixel_bits = 16         # assumed until COLMOD is seen
        self.col = None              # None = the full RAM
        self.row = None

    def metadata(self, key, value):
        if key == srd.SRD_CONF_SAMPLERATE:
            self.samplerate = value

    def start(self):
        self.out_ann = self.register(srd.OUTPUT_ANN)
        self.out_python = self.register(srd.OUTPUT_PYTHON)

    # ---- helpers ---------------------------------------------------------------------

    def _ann(self, ss, es, kind, strings):
        self.put(ss, es, self.out_ann, [kind, strings])

    def _warn(self, ss, es, text, tag):
        self._ann(ss, es, ANN_WARNING, [text, tag])

    def _dur(self, samples):
        if not self.samplerate:
            return '%d samples' % samples
        t = samples / float(self.samplerate)
        if t >= 1.0:
            return '%.2f s' % t
        if t >= 1e-3:
            return '%.2f ms' % (t * 1e3)
        return '%.1f us' % (t * 1e6)

    def _window(self):
        """(width, height) of the current address window."""
        swapped = self.madctl & 0x20
        columns, rows = (RAM_ROWS, RAM_COLUMNS) if swapped else (RAM_COLUMNS, RAM_ROWS)
        col = self.col or (0, columns - 1)
        row = self.row or (0, rows - 1)
        return max(col[1] - col[0] + 1, 0), max(row[1] - row[0] + 1, 0)

    # ---- command descriptions ---------------------------------------------------------

    def _describe(self, cmd, p):
        """Parameter text of a command whose parameter count is complete."""
        if cmd in (0x2A, 0x2B, 0x30):
            return '%d .. %d%s' % (_pair(p, 0), _pair(p, 2), ' [start > end]' if _pair(p, 0) > _pair(p, 2) else '')
        if cmd == 0x33:
            return 'top fixed %d, scroll %d, bottom fixed %d rows%s' % (
                _pair(p, 0), _pair(p, 2), _pair(p, 4),
                '' if _pair(p, 0) + _pair(p, 2) + _pair(p, 4) == RAM_ROWS else ' [sum != 320]')
        if cmd == 0x37:
            return 'start line %d' % _pair(p, 0)
        if cmd == 0x36:
            v = p[0]
            names = ('MY', 'MX', 'MV', 'ML', 'BGR', 'MH')
            bits = ' '.join(n for i, n in enumerate(names) if v & (0x80 >> i))
            return '0x%02X (%s%s)' % (v, bits or 'none', '' if v & 0x08 else ', RGB')
        if cmd == 0x3A:
            bits = _PIXEL_BITS.get(p[0] & 7)
            return '0x%02X (%s)' % (p[0], '%d bit/pixel' % bits if bits else 'reserved')
        if cmd == 0x26:
            return 'curve %s' % {1: '1', 2: '2', 4: '3', 8: '4'}.get(p[0], '? (0x%02X)' % p[0])
        if cmd == 0x35:
            return 'V-blank and H-blank' if p[0] & 1 else 'V-blank only'
        if cmd == 0x51:
            return 'brightness %d' % p[0]
        if cmd == 0x53:
            return 'brightness control %s, dimming %s, backlight %s' % tuple(
                'on' if p[0] & bit else 'off' for bit in (0x20, 0x08, 0x04))
        if cmd == 0x55:
            modes = ('off', 'user interface', 'still picture', 'moving image')
            return 'content adaptive %s' % modes[p[0] & 3]
        if cmd == 0xB1:
            diva, rtna = p[0] & 3, p[1] & 0x1F
            rate = ' (%.0f Hz)' % (615e3 / (rtna * (1 << diva) * 324)) if rtna >= 16 else ' [RTNA < 16]'
            return 'DIVA %d, RTNA %d%s' % (diva, rtna, rate)
        if cmd == 0xB4:
            return ', '.join('%s: %s inversion' % (mode, 'frame' if p[0] & bit else 'line')
                             for mode, bit in (('normal', 0x04), ('idle', 0x02), ('partial', 0x01)))
        if cmd == 0xC0:
            vrh = p[0] & 0x3F
            return 'VRH code %d (GVDD %.2f V)' % (vrh, 3.00 + 0.05 * (vrh - 3))
        if cmd == 0xC1:
            return 'BT code %d' % (p[0] & 7)
        if cmd == 0xC5:
            return 'VCOMH %.3f V, VCOML %.3f V' % (2.700 + 0.025 * (p[0] & 0x7F), -2.500 + 0.025 * (p[1] & 0x7F))
        if cmd == 0xC7:
            return 'VCOM offset %+d steps' % ((p[0] & 0x7F) - 64) if p[0] & 0x80 else 'VCOM offset from NVM'
        return _hex(p)

    def _finish_command(self):
        if self.cmd is None:
            return
        cmd, p = self.cmd, bytes(self.params)
        ss, es = self.cmd_ss, self.cmd_es
        self.cmd = None
        self.params = bytearray()
        name, want = _CMDS[cmd]
        if cmd in _PIXEL_COMMANDS:
            self._finish_pixels(cmd, ss, es, p)
            return
        detail = ''
        if want is not None and len(p) != want:
            detail = '%d parameter byte(s), expected %d (%s)' % (len(p), want, _hex(p))
            self._warn(ss, es, '%s has %d parameter byte(s), expected %d' % (name, len(p), want), 'PARAM?')
        elif p:
            detail = self._describe(cmd, p)
            if cmd == 0x36:
                self.madctl = p[0]
            elif cmd == 0x3A:
                self.pixel_bits = _PIXEL_BITS.get(p[0] & 7, 16)
            elif cmd == 0x2A:
                self.col = (_pair(p, 0), _pair(p, 2))
            elif cmd == 0x2B:
                self.row = (_pair(p, 0), _pair(p, 2))
        text = '0x%02X %s' % (cmd, name) + (': ' + detail if detail else '')
        self._ann(ss, es, ANN_COMMAND, [text, '0x%02X %s' % (cmd, name), name])
        self.put(ss, es, self.out_python, ('COMMAND', (cmd, p)))

    def _finish_pixels(self, cmd, ss, es, data):
        name = _CMDS[cmd][0]
        n = len(data)
        w, h = self._window()
        pixels = n * 8 // self.pixel_bits
        text = '0x%02X %s: window %d x %d, %d bytes, %d pixels' % (cmd, name, w, h, n, pixels)
        self._ann(ss, es, ANN_PIXELS, [text, '%s %d px' % (name, pixels), name])
        self.put(ss, es, self.out_python, ('PIXELS', data))
        # 12-bit pixels pack two into three bytes; an odd last pixel takes two.
        if self.pixel_bits == 12:
            whole = n % 3 != 1
        else:
            whole = n % (2 if self.pixel_bits == 16 else 3) == 0
        if not whole:
            self._warn(ss, es, 'Pixel data is %d bytes, not a multiple of the %d-bit pixel size' % (
                n, self.pixel_bits), 'SIZE?')
        if pixels > w * h:
            self._warn(ss, es, '%d pixels exceed the %d x %d window (the write pointer wraps)' % (
                pixels, w, h), 'OVER?')

    # ---- bytes ------------------------------------------------------------------------

    def _command_byte(self, ss, es, value):
        self._finish_command()
        self.stream = None
        if self.pending:
            name = self.pending + '_done'
            self._ann(ss, es, ANN_TIMING, ['%s: next command' % name, name, '←T'])
            self.pending = None
        if value in _TIMED:
            name = _TIMED[value] + '_start'
            self._ann(ss, es, ANN_TIMING, ['%s: %s sent' % (name, _CMDS[value][0]), name, 'T→'])
            self.pending = _TIMED[value]
        if value not in _CMDS:
            self._warn(ss, es, 'Unknown ILI9341 command 0x%02X' % value, 'CMD?')
            self._ann(ss, es, ANN_COMMAND, ['0x%02X unknown command' % value, '0x%02X ?' % value, '%02X' % value])
            return
        if value in _STATUS:
            self._ann(ss, es, ANN_STATUS, list(_STATUS[value]))
        if value == 0x01:
            self._defaults()
            self.pixel_bits = 18
            self.asleep = True
        elif value == 0x10:
            self.asleep = True
        elif value == 0x11:
            self.asleep = False
        elif value == 0x2C and self.asleep:
            self._warn(ss, es, 'RAMWR while the controller is asleep', 'ASLEEP?')
        self.cmd = value
        self.cmd_ss = ss
        self.cmd_es = es
        self.params = bytearray()

    def _byte_done(self, ss, es, dc, mosi):
        if dc == 0:
            self._command_byte(ss, es, mosi)
        elif self.cmd is not None:
            self.params.append(mosi)
            self.cmd_es = es
        elif self.stream is not None:
            # The memory write goes on after a pause: report it as a new run.
            self.cmd, self.cmd_ss, self.cmd_es, self.stream = self.stream, ss, es, None
            self.params = bytearray([mosi])
        else:
            self._warn(ss, es, 'Data byte 0x%02X without a command' % mosi, 'DATA?')

    # ---- packets from display_spi -----------------------------------------------------

    def decode(self, ss, es, data):
        kind, value = data
        if kind == 'BYTE':
            dc, mosi, _miso = value
            self._byte_done(ss, es, dc, mosi)
        elif kind == 'IDLE':
            stream = self.cmd if self.cmd in _PIXEL_COMMANDS else None
            self._finish_command()
            self.stream = stream or self.stream
        elif kind == 'RESET':
            if value:
                self._finish_command()
                self.res_ss = ss
                self.pending = None
            elif self.res_ss is not None:
                d = self._dur(ss - self.res_ss)
                self._ann(self.res_ss, ss, ANN_STATUS, ['RES# low for ' + d, 'RES# ' + d, 'RES#'])
                self.res_ss = None
                self._defaults()
                self.pixel_bits = 18
                self.asleep = True
