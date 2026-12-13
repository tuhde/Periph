import sigrokdecode as srd

ANN_COMMAND = 0
ANN_PIXELS  = 1
ANN_STATUS  = 2
ANN_TIMING  = 3
ANN_WARNING = 4

# Largest controller RAM; the module's GM pins may select 128 x 160 or 132 x 132.
RAM_COLUMNS = 132
RAM_ROWS = 162

_PIXEL_COMMANDS = (0x2C, 0x3C)          # RAMWR, WRMEMC: an open-ended run of data bytes

# Command byte -> (name, number of parameter bytes; None = not checked).
_CMDS = {
    0x00: ('NOP', 0), 0x01: ('SWRESET', 0),
    0x04: ('RDDID', None), 0x09: ('RDDST', None), 0x0A: ('RDDPM', None), 0x0B: ('RDDMADCTL', None),
    0x0C: ('RDDCOLMOD', None), 0x0D: ('RDDIM', None), 0x0E: ('RDDSM', None),
    0x10: ('SLPIN', 0), 0x11: ('SLPOUT', 0), 0x12: ('PTLON', 0), 0x13: ('NORON', 0),
    0x20: ('INVOFF', 0), 0x21: ('INVON', 0), 0x26: ('GAMSET', 1), 0x28: ('DISPOFF', 0),
    0x29: ('DISPON', 0), 0x2A: ('CASET', 4), 0x2B: ('RASET', 4), 0x2C: ('RAMWR', None),
    0x2D: ('RGBSET', None), 0x2E: ('RAMRD', None), 0x30: ('PTLAR', 4), 0x33: ('VSCRDEF', 6),
    0x34: ('TEOFF', 0), 0x35: ('TEON', 1), 0x36: ('MADCTL', 1), 0x37: ('VSCSAD', 2),
    0x38: ('IDMOFF', 0), 0x39: ('IDMON', 0), 0x3A: ('COLMOD', 1),
    0xB1: ('FRMCTR1', 3), 0xB2: ('FRMCTR2', 3), 0xB3: ('FRMCTR3', 6), 0xB4: ('INVCTR', 1),
    0xB6: ('DISSET5', None), 0xC0: ('PWCTR1', 3), 0xC1: ('PWCTR2', 1), 0xC2: ('PWCTR3', 2),
    0xC3: ('PWCTR4', 2), 0xC4: ('PWCTR5', 2), 0xC5: ('VMCTR1', 1), 0xC7: ('VMOFCTR', 1),
    0xD1: ('WRID2', 1), 0xD2: ('WRID3', 1), 0xD9: ('NVCTR1', None),
    0xDA: ('RDID1', None), 0xDB: ('RDID2', None), 0xDC: ('RDID3', None),
    0xDE: ('NVCTR2', None), 0xDF: ('NVCTR3', None),
    0xE0: ('GMCTRP1', 16), 0xE1: ('GMCTRN1', 16), 0xF0: ('EXTCTRL', None),
    0xF6: ('EXTCTRL', None), 0xFC: ('PWCTR6', None),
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

# Command byte -> timing check name (see specs/display/st7735_timing.conf).
_TIMED = {0x01: 'swreset_recovery', 0x11: 'sleep_out', 0x10: 'sleep_in'}

# COLMOD interface pixel format code -> bits per pixel.
_PIXEL_BITS = {3: 12, 5: 16, 6: 18}


def _hex(bs, limit=14):
    s = ' '.join('%02X' % b for b in bs[:limit])
    return s + (' ...(%d)' % len(bs) if len(bs) > limit else '')


def _pair(p, i):
    return (p[i] << 8) | p[i + 1]


class Decoder(srd.Decoder):
    api_version = 3
    id = 'periph_st7735'
    name = 'ST7735 (Periph)'
    longname = 'Sitronix ST7735 colour TFT controller'
    desc = ('Decode the command and pixel stream of an ST7735 TFT controller (up to 132x162, 4-wire SPI) '
            'from the `display_spi` connection decoder.')
    license = 'gplv2+'
    inputs = ['display_spi']
    outputs = ['periph_st7735']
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
            total = _pair(p, 0) + _pair(p, 2) + _pair(p, 4)
            return 'top fixed %d, scroll %d, bottom fixed %d rows%s' % (
                _pair(p, 0), _pair(p, 2), _pair(p, 4),
                '' if total in (132, 160, 162) else ' [sum does not match a RAM height]')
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
        if cmd in (0xB1, 0xB2, 0xB3):
            modes = []
            for i in range(0, len(p), 3):
                rtn, front, back = p[i] & 0x0F, p[i + 1] & 0x3F, p[i + 2] & 0x3F
                modes.append('RTN %d, front porch %d, back porch %d' % (rtn, front, back))
            if cmd == 0xB3:
                modes = ['dot inversion: ' + modes[0], 'line inversion: ' + modes[1]]
            return '; '.join(modes)
        if cmd == 0xB4:
            return ', '.join('%s %s inversion' % (mode, 'column' if p[0] & bit else 'dot')
                             for mode, bit in (('normal', 4), ('idle', 2), ('partial', 1)))
        if cmd == 0xC0:
            return 'AVDD %.1f V, GVDD %.2f V, GVCL -%.2f V' % (
                4.5 + 0.1 * (p[0] >> 5), 4.7 - 0.05 * (p[0] & 0x1F), 4.7 - 0.05 * (p[1] & 0x1F))
        if cmd == 0xC1:
            return 'VGH25 code %d, VGL code %d, VGH code %d' % (p[0] >> 6, (p[0] >> 2) & 3, p[0] & 3)
        if cmd == 0xC5:
            return 'code %d (-%.3f V)' % (p[0] & 0x3F, 0.425 + 0.025 * (p[0] & 0x3F))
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
            self._warn(ss, es, 'Unknown ST7735 command 0x%02X' % value, 'CMD?')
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
