import sigrokdecode as srd

ANN_COMMAND = 0
ANN_PIXELS  = 1
ANN_STATUS  = 2
ANN_WARNING = 3

WIDTH = 128
HEIGHT = 128

# Command byte -> (name, short tag, number of parameter bytes).
# The SSD1351 receives its parameters with D/C# high, directly after the command byte (sent with
# D/C# low). 0x5C (Write RAM) is followed by an open-ended run of pixel data, also with D/C# high.
_CMDS = {
    0x15: ('Set column address', 'COL', 2),
    0x75: ('Set row address', 'ROW', 2),
    0x5C: ('Write RAM', 'WRRAM', 0),
    0x5D: ('Read RAM (parallel interfaces only)', 'RDRAM', 0),
    0x96: ('Horizontal scroll setup', 'SCRSET', 5),
    0x9E: ('Stop scrolling', 'SCROFF', 0),
    0x9F: ('Start scrolling', 'SCRON', 0),
    0xA0: ('Set re-map and colour depth', 'REMAP', 1),
    0xA1: ('Set display start line', 'STLINE', 1),
    0xA2: ('Set display offset', 'OFFSET', 1),
    0xA4: ('Display mode: all pixels off (GS0)', 'ALLOFF', 0),
    0xA5: ('Display mode: all pixels on (GS63)', 'ALLON', 0),
    0xA6: ('Display mode: normal', 'NORMAL', 0),
    0xA7: ('Display mode: inverse', 'INV', 0),
    0xAB: ('Function selection (VDD regulator)', 'FUNC', 1),
    0xAD: ('NOP', 'NOP', 0),
    0xAE: ('Sleep mode on (display off)', 'OFF', 0),
    0xAF: ('Sleep mode off (display on)', 'ON', 0),
    0xB0: ('NOP', 'NOP', 0),
    0xB1: ('Set phase length', 'PHASE', 1),
    0xB3: ('Set clock divider / oscillator frequency', 'CLKDIV', 1),
    0xB4: ('Set segment low voltage (VSL)', 'VSL', 3),
    0xB5: ('Set GPIO', 'GPIO', 1),
    0xB6: ('Set second pre-charge period', 'PRE2', 1),
    0xB8: ('Set gray scale table (GS1..GS63)', 'GRAY', 63),
    0xB9: ('Use built-in linear gray scale table', 'LINGRAY', 0),
    0xBB: ('Set pre-charge voltage', 'PREV', 1),
    0xBE: ('Set VCOMH voltage', 'VCOMH', 1),
    0xC1: ('Set contrast current A / B / C', 'CONT', 3),
    0xC7: ('Master contrast current control', 'MCONT', 1),
    0xCA: ('Set multiplex ratio', 'MUX', 1),
    0xD1: ('NOP', 'NOP', 0),
    0xE3: ('NOP', 'NOP', 0),
    0xFD: ('Set command lock', 'LOCK', 1),
}

# Commands the chip ignores after reset until 0xFD 0xB1 has been sent.
_LOCKED = (0xA2, 0xB1, 0xB3, 0xBB, 0xBE)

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


def _hex(bs, limit=10):
    s = ' '.join('%02X' % b for b in bs[:limit])
    return s + (' ...(%d)' % len(bs) if len(bs) > limit else '')


def _rgb565(v):
    r = (v >> 11) & 0x1F
    g = (v >> 5) & 0x3F
    b = v & 0x1F
    return '#%02X%02X%02X' % ((r << 3) | (r >> 2), (g << 2) | (g >> 4), (b << 3) | (b >> 2))


class Decoder(srd.Decoder):
    api_version = 3
    id = 'ssd1351'
    name = 'SSD1351'
    longname = 'Solomon Systech SSD1351 RGB OLED controller'
    desc = ('Decode the command stream of an SSD1351 128x128 RGB OLED controller '
            '(e.g. Waveshare 1.5inch RGB OLED) from the `display_spi` connection decoder.')
    license = 'gplv2+'
    inputs = ['display_spi']
    outputs = ['ssd1351']
    tags = ['Display', 'IC']

    annotations = (
        ('command', 'Command'),
        ('pixels',  'Pixel data'),
        ('status',  'Status'),
        ('warning', 'Warning'),
    )
    annotation_rows = (
        ('data',     'Data',     (ANN_COMMAND, ANN_PIXELS)),
        ('status',   'Status',   (ANN_STATUS,)),
        ('warnings', 'Warnings', (ANN_WARNING,)),
    )

    def put(self, ss, es, out, data):
        if out == self.out_ann and data[0] != ANN_WARNING:
            data = [data[0], _with_short(data[1])]
        super().put(ss, es, out, data)

    def __init__(self):
        self.reset()

    def reset(self):
        self.samplerate = None
        self.cmd = None
        self.cmd_ss = None
        self.cmd_es = None
        self.params = bytearray()
        self.pix_ss = None
        self.pix_es = None
        self.pixels = bytearray()
        self.ram_mode = False        # a 0x5C was seen: D/C# high bytes are pixel data
        self.res_ss = None
        self.col = (0, WIDTH - 1)
        self.row = (0, HEIGHT - 1)
        self.unlocked = False        # 0xFD 0xB1 seen
        self.scroll_stopped = False  # 0x9E seen and no RAM written since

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

    # ---- command descriptions ---------------------------------------------------------

    def _describe(self, cmd, p):
        name, short, want = _CMDS[cmd]
        n = len(p)
        a = ''
        if n < want:
            a = 'incomplete: %d of %d parameter byte(s) (%s)' % (n, want, _hex(p))
        elif cmd == 0x15 or cmd == 0x75:
            a = '%d .. %d%s' % (p[0], p[1], ' [start > end]' if p[0] > p[1] else '')
        elif cmd == 0xA0:
            v = p[0]
            depth = {0: '65k colours', 1: '65k colours', 2: '262k colours', 3: '262k colours, format 2'}[v >> 6]
            a = '%s, %s increment, column %s, colour sequence %s, COM scan %s, COM split %s' % (
                depth, 'vertical' if v & 1 else 'horizontal',
                'remapped (127 -> 0)' if v & 2 else 'normal', 'C-B-A' if v & 4 else 'A-B-C',
                'reversed' if v & 0x10 else 'normal', 'odd/even' if v & 0x20 else 'sequential')
        elif cmd in (0xA1, 0xA2):
            a = '%d' % p[0]
        elif cmd == 0xAB:
            a = '%s' % ('internal VDD regulator' if p[0] & 1 else 'external VDD')
        elif cmd == 0xB1:
            a = 'phase 1 = %d DCLK, phase 2 = %d DCLK' % (2 * (p[0] & 0xF) + 1, p[0] >> 4)
        elif cmd == 0xB3:
            a = 'divide by %d, oscillator setting %d' % (1 << min(p[0] & 0xF, 10), p[0] >> 4)
        elif cmd == 0xB4:
            a = '%s (A=0x%02X B=0x%02X C=0x%02X)' % (
                'internal VSL' if (p[0] & 3) == 2 else 'external VSL', p[0], p[1], p[2])
        elif cmd == 0xB5:
            modes = ('HiZ input disabled', 'HiZ input enabled', 'output low', 'output high')
            a = 'GPIO0 %s, GPIO1 %s' % (modes[p[0] & 3], modes[(p[0] >> 2) & 3])
        elif cmd == 0xB6:
            a = '%d DCLK' % (p[0] & 0xF)
        elif cmd == 0xB8:
            a = 'GS1..GS63 = %s' % _hex(p, 8)
        elif cmd == 0xBB:
            a = '0x%02X (%.2f x VCC)' % (p[0], 0.20 + 0.40 * (p[0] & 0x1F) / 31.0)
        elif cmd == 0xBE:
            a = '0x%02X' % p[0]
        elif cmd == 0xC1:
            a = 'A=%d B=%d C=%d' % (p[0], p[1], p[2])
        elif cmd == 0xC7:
            a = '%d / 16' % ((p[0] & 0xF) + 1)
        elif cmd == 0xCA:
            a = '%d MUX (%d rows)' % ((p[0] & 0x7F) + 1, (p[0] & 0x7F) + 1)
        elif cmd == 0xFD:
            a = '0x%02X (%s)' % (p[0], 'unlock' if p[0] == 0x12 else 'lock' if p[0] == 0x16 else
                                 'unlock commands A2/B1/B3/BB/BE' if p[0] == 0xB1 else
                                 'lock commands A2/B1/B3/BB/BE' if p[0] == 0xB0 else 'unexpected value')
        elif cmd == 0x96:
            a = '%s %d column(s) per step, start row %d, %d rows, interval %s' % (
                'toward SEG0' if p[0] & 0x80 else 'toward SEG127' if p[0] & 0x7F else 'no scroll',
                p[0] & 0x7F, p[1], p[2], ('test', 'normal (6 frames)', 'slow (10 frames)', 'slowest (200 frames)')[p[4] & 3]
                if len(p) > 4 else '?')
        elif n:
            a = _hex(p)
        text = '0x%02X %s' % (cmd, name) + (': ' + a if a else '')
        return text, short

    def _finish_command(self):
        if self.cmd is None:
            return
        cmd, p = self.cmd, bytes(self.params)
        text, short = self._describe(cmd, p)
        want = _CMDS[cmd][2]
        self.put(self.cmd_ss, self.cmd_es, self.out_ann, [ANN_COMMAND, [text, '0x%02X %s' % (cmd, short), short]])
        self.put(self.cmd_ss, self.cmd_es, self.out_python, ('COMMAND', (cmd, p)))
        if len(p) < want:
            self._warn(self.cmd_ss, self.cmd_es,
                       'Command 0x%02X has %d of %d parameter byte(s)' % (cmd, len(p), want), 'PARAM?')
        else:
            if cmd in _LOCKED and not self.unlocked:
                self._warn(self.cmd_ss, self.cmd_es,
                           'Command 0x%02X is locked after reset: send 0xFD 0xB1 first (the chip ignores it)' % cmd,
                           'LOCKED?')
            if cmd == 0xFD and p[0] == 0xB1:
                self.unlocked = True
            elif cmd == 0xFD and p[0] == 0xB0:
                self.unlocked = False
            elif cmd == 0x15:
                self.col = (p[0], p[1])
                if p[0] > p[1] or p[1] >= WIDTH:
                    self._warn(self.cmd_ss, self.cmd_es, 'Column address %d..%d outside 0..%d' % (
                        p[0], p[1], WIDTH - 1), 'COL?')
            elif cmd == 0x75:
                self.row = (p[0], p[1])
                if p[0] > p[1] or p[1] >= HEIGHT:
                    self._warn(self.cmd_ss, self.cmd_es, 'Row address %d..%d outside 0..%d' % (
                        p[0], p[1], HEIGHT - 1), 'ROW?')
            elif cmd == 0xB8:
                bad = [i + 1 for i in range(len(p)) if p[i] > 180 or (i > 0 and p[i] <= p[i - 1] + 1)]
                if bad:
                    self._warn(self.cmd_ss, self.cmd_es,
                               'Gray table violates the increasing rule (0..180, each > previous + 1) at GS%d' % bad[0],
                               'GRAY?')
            elif cmd == 0x9E:
                self.scroll_stopped = True
            elif cmd == 0x9F and self.scroll_stopped:
                self._warn(self.cmd_ss, self.cmd_es,
                           'Scrolling restarted after 0x9E without rewriting the display RAM', 'RAM?')
        if cmd == 0x5C:
            self.ram_mode = True
        else:
            self.ram_mode = False
        self.cmd = None
        self.params = bytearray()

    def _finish_pixels(self):
        if self.pix_ss is None:
            return
        n = len(self.pixels)
        w = self.col[1] - self.col[0] + 1
        h = self.row[1] - self.row[0] + 1
        px = n // 2
        words = [(self.pixels[i] << 8) | self.pixels[i + 1] for i in range(0, n - 1, 2)]
        hist = {}
        for v in words:
            hist[v] = hist.get(v, 0) + 1
        top = sorted(hist.items(), key=lambda kv: -kv[1])[:3]
        colours = ', '.join('%s x%d' % (_rgb565(v), k) for v, k in top)
        text = 'Pixel data: %d bytes = %d px, window %d x %d (%d px); %d distinct: %s' % (
            n, px, w, h, w * h, len(hist), colours)
        self.put(self.pix_ss, self.pix_es, self.out_ann,
                 [ANN_PIXELS, [text, 'Pixels %d bytes' % n, 'Pixels']])
        self.put(self.pix_ss, self.pix_es, self.out_python, ('PIXELS', bytes(self.pixels)))
        self.scroll_stopped = False
        if n % 2:
            self._warn(self.pix_ss, self.pix_es, 'Pixel data is %d bytes, not a multiple of 2' % n, 'ODD?')
        if px > w * h > 0:
            self._warn(self.pix_ss, self.pix_es,
                       '%d pixels exceed the %d x %d window (the write pointer wraps)' % (px, w, h), 'SIZE?')
        self.pix_ss = None
        self.pixels = bytearray()

    # ---- bytes ------------------------------------------------------------------------

    def _byte_done(self, ss, es, value, dc):
        if dc == 1:
            # D/C# high: a parameter of the current command, or RAM data after 0x5C.
            if self.cmd is not None and len(self.params) < _CMDS[self.cmd][2]:
                self.params.append(value)
                self.cmd_es = es
                if len(self.params) == _CMDS[self.cmd][2]:
                    self._finish_command()
                return
            self._finish_command() if self.cmd is not None else None
            if not self.ram_mode:
                self._warn(ss, es, 'Data byte 0x%02X outside a Write RAM (0x5C) or a command parameter' % value, 'DATA?')
                return
            if self.pix_ss is None:
                self.pix_ss = ss
            self.pix_es = es
            self.pixels.append(value)
            return
        self._finish_pixels()
        self._finish_command()
        self.ram_mode = False
        # D/C# low: a new command byte.
        if value not in _CMDS:
            self._warn(ss, es, 'Unknown SSD1351 command 0x%02X' % value, 'CMD?')
            self.put(ss, es, self.out_ann, [ANN_COMMAND, ['0x%02X unknown command' % value, '0x%02X' % value]])
            return
        self.cmd = value
        self.cmd_ss = ss
        self.cmd_es = es
        self.params = bytearray()
        if _CMDS[value][2] == 0:
            self._finish_command()

    # ---- packets from display_spi -----------------------------------------------------

    def decode(self, ss, es, data):
        kind, value = data
        if kind == 'BYTE':
            dc, mosi, _miso = value
            self._byte_done(ss, es, mosi, dc)
        elif kind == 'IDLE':
            self._finish_command()
            self._finish_pixels()
        elif kind == 'RESET':
            if value:
                self.res_ss = ss
                self.unlocked = False
            elif self.res_ss is not None:
                d = ss - self.res_ss
                self.put(self.res_ss, ss, self.out_ann,
                         [ANN_STATUS, ['RES# low for ' + self._dur(d), 'RES# ' + self._dur(d), 'RES#']])
                self.res_ss = None
