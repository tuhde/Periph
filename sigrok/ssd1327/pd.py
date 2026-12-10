import sigrokdecode as srd

ADDRS = (0x3C, 0x3D)
COLUMNS = 64          # RAM column bytes (two pixels each)

ANN_CTRL    = 0
ANN_CMD     = 1
ANN_DATA    = 2
ANN_READ    = 3
ANN_STATUS  = 4
ANN_WARNING = 5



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


def _warn_tag(msg):
    m = msg.lower()
    if 'argument' in m or 'missing' in m:
        return 'ARG?'
    if 'not in the ssd1327' in m or 'unknown' in m:
        return 'BAD?'
    if 'column' in m:
        return 'COL?'
    return 'WARN'


# command byte -> (argument bytes, name)
_CMDS = {
    0x15: (2, 'Set column address'),
    0x75: (2, 'Set row address'),
    0x81: (1, 'Set contrast'),
    0xA0: (1, 'Set re-map'),
    0xA1: (1, 'Set display start line'),
    0xA2: (1, 'Set display offset'),
    0xA4: (0, 'Normal display'),
    0xA5: (0, 'Entire display on (GS15)'),
    0xA6: (0, 'Entire display off (GS0)'),
    0xA7: (0, 'Inverse display'),
    0xA8: (1, 'Set multiplex ratio'),
    0xAB: (1, 'Function selection A (VDD regulator)'),
    0xAE: (0, 'Display off'),
    0xAF: (0, 'Display on'),
    0xB1: (1, 'Set phase length'),
    0xB3: (1, 'Set clock divide / oscillator'),
    0xB5: (1, 'Set GPIO'),
    0xB6: (1, 'Set second pre-charge period'),
    0xB8: (15, 'Set gray scale table'),
    0xB9: (0, 'Select default linear gray scale table'),
    0xBC: (1, 'Set pre-charge voltage'),
    0xBE: (1, 'Set VCOMH voltage'),
    0xD5: (1, 'Function selection B'),
    0xFD: (1, 'Set command lock'),
    0x26: (7, 'Continuous horizontal scroll right'),
    0x27: (7, 'Continuous horizontal scroll left'),
    0x2E: (0, 'Deactivate scroll'),
    0x2F: (0, 'Activate scroll'),
}


def cmd_info(code):
    """Return (argument bytes needed, name) for a command byte, or None if it is not an SSD1327 command."""
    return _CMDS.get(code)


class _Core:
    """Command table, RAM tracker and annotations shared by the I2C and SPI decoders."""

    def put(self, ss, es, out, data):
        if out == self.out_ann and data[0] != ANN_WARNING:
            data = [data[0], _with_short(data[1])]
        super().put(ss, es, out, data)

    def reset(self):
        self.state = 'IDLE'
        self.is_read = False
        self.ss_block = None
        self.expect_ctrl = True
        self.co = 0
        self.dc = 0
        self.ctrl_first = True
        self.cmd_count = 0
        self.pend = None         # [code, need, args, ss]
        self.run = bytearray()
        self.run_ss = None
        self.run_es = None
        self.run_pos = None
        self.col0, self.col1 = 0, 63
        self.row0, self.row1 = 0, 127
        self.col, self.row = 0, 0
        self.remap = 0x00
        self.display_on = None
        self.locked = False
        self.scrolling = False
        self.res_ss = None
        self.run_pos_seen = False
        self.ctrl_first_seen = None

    def start(self):
        self.out_ann = self.register(srd.OUTPUT_ANN)
        self.out_python = self.register(srd.OUTPUT_PYTHON)

    # ---- helpers ---------------------------------------------------------------------

    def _ann(self, ss, es, cls, *strings):
        self.put(ss, es, self.out_ann, [cls, list(strings)])

    def _warn(self, ss, es, msg):
        self.put(ss, es, self.out_ann, [ANN_WARNING, [msg, _warn_tag(msg)]])

    def _py(self, ss, es, kind, value):
        super().put(ss, es, self.out_python, (kind, value))

    # ---- command decoding -------------------------------------------------------------

    def _decode_cmd(self, code, args):
        n = code
        if n == 0x15:
            if len(args) == 2:
                self.col0, self.col1 = args[0] & 0x7F, args[1] & 0x7F
                self.col = self.col0
                return 'Set column address %d..%d (pixels %d..%d)' % (self.col0, self.col1, self.col0 * 2, self.col1 * 2 + 1)
            return 'Set column address'
        if n == 0x75:
            if len(args) == 2:
                self.row0, self.row1 = args[0] & 0x7F, args[1] & 0x7F
                self.row = self.row0
                return 'Set row address %d..%d' % (self.row0, self.row1)
            return 'Set row address'
        if n == 0x81:
            return 'Set contrast %d (0x%02X)' % (args[0], args[0]) if args else 'Set contrast'
        if n == 0xA0:
            if args:
                self.remap = args[0]
                bits = []
                if args[0] & 0x01: bits.append('column address remap')
                if args[0] & 0x02: bits.append('nibble remap')
                if args[0] & 0x04: bits.append('vertical increment')
                if args[0] & 0x10: bits.append('COM remap')
                if args[0] & 0x40: bits.append('COM split odd/even')
                return 'Set re-map 0x%02X (%s)' % (args[0], ', '.join(bits) if bits else 'default')
            return 'Set re-map'
        if n == 0xA1:
            return 'Set display start line %d' % (args[0] & 0x7F) if args else 'Set display start line'
        if n == 0xA2:
            return 'Set display offset %d' % (args[0] & 0x7F) if args else 'Set display offset'
        if n in (0xA4, 0xA5, 0xA6, 0xA7):
            return {0xA4: 'Display mode normal', 0xA5: 'Entire display on (GS15)',
                    0xA6: 'Entire display off (GS0)', 0xA7: 'Display mode inverse'}[n]
        if n == 0xA8:
            return 'Set multiplex ratio %d' % ((args[0] & 0x7F) + 1) if args else 'Set multiplex ratio'
        if n == 0xAB:
            return 'VDD regulator %s' % ('internal' if args[0] & 1 else 'external') if args else 'Function selection A'
        if n in (0xAE, 0xAF):
            self.display_on = bool(n & 1)
            return 'Display %s' % ('on' if n & 1 else 'off')
        if n == 0xB1:
            return 'Set phase length: phase 1 = %d, phase 2 = %d DCLK' % (args[0] & 0x0F, args[0] >> 4) if args else 'Set phase length'
        if n == 0xB3:
            return 'Set clock: divide %d, oscillator %d' % ((args[0] & 0x0F) + 1, args[0] >> 4) if args else 'Set clock divide / oscillator'
        if n == 0xB5:
            return 'Set GPIO mode %d' % (args[0] & 3) if args else 'Set GPIO'
        if n == 0xB6:
            return 'Set second pre-charge period %d DCLK' % (args[0] & 0x0F) if args else 'Set second pre-charge period'
        if n == 0xB8:
            if len(args) == 15:
                return 'Set gray scale table: ' + ' '.join(str(a) for a in args)
            return 'Set gray scale table'
        if n == 0xB9:
            return 'Select default linear gray scale table'
        if n == 0xBC:
            return 'Set pre-charge voltage %d' % args[0] if args else 'Set pre-charge voltage'
        if n == 0xBE:
            return 'Set VCOMH voltage %d' % args[0] if args else 'Set VCOMH voltage'
        if n == 0xD5:
            if args:
                return 'Function selection B: second pre-charge %s, VSL %s' % (
                    'on' if args[0] & 2 else 'off', 'external' if args[0] & 1 else 'internal')
            return 'Function selection B'
        if n == 0xFD:
            if args:
                self.locked = args[0] == 0x16
                return 'Command lock: %s (0x%02X)' % ('locked' if self.locked else 'unlocked', args[0])
            return 'Set command lock'
        if n in (0x26, 0x27):
            if len(args) == 7:
                return 'Horizontal scroll %s: rows %d..%d, columns %d..%d, interval %d' % (
                    'right' if n == 0x26 else 'left', args[1], args[3], args[4], args[5], args[2])
            return 'Horizontal scroll setup'
        if n == 0x2E:
            self.scrolling = False
            return 'Deactivate scroll (RAM must be rewritten)'
        if n == 0x2F:
            self.scrolling = True
            return 'Activate scroll'
        return 'Command 0x%02X' % n

    def _flush_cmd(self, ss, es, missing_ok=False):
        p = self.pend
        if p is None:
            return
        code, need, args, pss = p
        self.pend = None
        if len(args) < need and not missing_ok:
            self._warn(pss, es, 'Missing argument byte(s) for command 0x%02X' % code)
        text = self._decode_cmd(code, args)
        info = cmd_info(code)
        name = info[1] if info else 'Command'
        raw = '0x%02X' % code + ''.join(' 0x%02X' % a for a in args[:4]) + (' ...' if len(args) > 4 else '')
        self._ann(pss, es, ANN_CMD, '%s: %s' % (raw, text), text, name)
        self._py(pss, es, 'COMMAND', (code, text))
        if code in (0xAE, 0xAF):
            self._ann(pss, es, ANN_STATUS, 'Display %s' % ('on' if code & 1 else 'off'), 'ON' if code & 1 else 'OFF')

    def _command_byte(self, b, ss, es):
        """One byte of a command stream (control byte D/C = 0, or D/C low on SPI)."""
        self.cmd_count += 1
        if self.pend is not None:
            code, need, args, pss = self.pend
            args.append(b)
            if len(args) >= need:
                self._flush_cmd(pss, es)
            return
        info = cmd_info(b)
        if info is None:
            self._ann(ss, es, ANN_CMD, 'Unknown command 0x%02X' % b, '0x%02X?' % b, '?')
            self._warn(ss, es, 'Command 0x%02X is not in the SSD1327 command set' % b)
            return
        if self.locked and b != 0xFD:
            self._warn(ss, es, 'Command 0x%02X sent while the interface is locked (0xFD 0x12 unlocks)' % b)
        if self.scrolling and b in (0x15, 0x75, 0x26, 0x27):
            self._warn(ss, es, 'Command 0x%02X sent while scrolling is active (stop it first with 0x2E)' % b)
        self.pend = [b, info[0], [], ss]
        if info[0] == 0:
            self._flush_cmd(ss, es)

    # ---- data run ---------------------------------------------------------------------

    def _flush_run(self):
        if not self.run:
            return
        data = bytes(self.run)
        row, col = self.run_pos
        head = ' '.join('%02X' % b for b in data[:8]) + (' ...' if len(data) > 8 else '')
        self._ann(self.run_ss, self.run_es, ANN_DATA,
                  'RAM write: row %d col %d (%d bytes = %d pixels): %s' % (row, col, len(data), len(data) * 2, head),
                  'r%d c%d %d B' % (row, col, len(data)),
                  'r%d' % row)
        self._py(self.run_ss, self.run_es, 'DATA', (row, col, data))
        self.run = bytearray()

    def _data_byte(self, b, ss, es):
        if not self.run:
            self.run_ss = ss
            self.run_pos = (self.row, self.col)
        self.run.append(b)
        self.run_es = es
        if self.remap & 0x04:          # vertical increment: down the column, then the next column
            self.row += 1
            if self.row > self.row1:
                self.row = self.row0
                self.col += 1
                if self.col > self.col1:
                    self.col = self.col0
        else:                          # horizontal increment: along the row, then the next row
            self.col += 1
            if self.col > self.col1:
                self.col = self.col0
                self.row += 1
                if self.row > self.row1:
                    self.row = self.row0

    def _end_payload(self, es):
        if self.pend is not None:
            self._flush_cmd(self.pend[3], es)
        self._flush_run()

    # ---- SPI --------------------------------------------------------------------------

    def _decode_spi(self, ss, es, ptype, pdata):
        """Packets of display_spi: every byte is its own CS window; D/C low = command byte (arguments of
        multi-byte commands are command bytes too), high = display RAM data."""
        if ptype == 'BYTE':
            dc, value, _miso = pdata
            if dc:
                if self.pend is not None:
                    self._flush_cmd(self.pend[3], ss)
                self._data_byte(value, ss, es)
            else:
                self._flush_run()
                self._command_byte(value, ss, es)
        elif ptype == 'IDLE':
            self._end_payload(ss)
        elif ptype == 'RESET':
            if pdata:
                self.res_ss = ss
            elif self.res_ss is not None:
                self._ann(self.res_ss, ss, ANN_STATUS, 'RES low', 'RES')
                self.res_ss = None
                self.locked = False
                self.scrolling = False

    # ---- I2C --------------------------------------------------------------------------

    def _finish(self, es):
        if self.state == 'IDLE':
            return
        if self.is_read:
            return
        self._end_payload(es)
        if self.cmd_count == 0 and not self.run_pos_seen and self.ctrl_first_seen == (0, 0):
            self._warn(self.ss_block, es, 'Control byte Co=0 D/C=0 but no command bytes follow')

    def _decode_i2c(self, ss, es, ptype, pdata):
        if ptype in ('START', 'START REPEAT'):
            self._finish(ss)
            self.state = 'ADDR'
            self.ss_block = ss
            self.pend = None
            self.run = bytearray()
            self.expect_ctrl = True
            self.cmd_count = 0
            self.run_pos_seen = False
            self.ctrl_first_seen = None
            return

        if ptype in ('ADDRESS READ', 'ADDRESS WRITE'):
            if pdata not in ADDRS:
                self.state = 'IDLE'
                return
            self.is_read = ptype == 'ADDRESS READ'
            self.state = 'DATA'
            if self.is_read:
                self._warn(ss, es, 'The SSD1327 is write-only: a read transfer returns no meaningful data')
            return

        if ptype == 'STOP':
            self._finish(es)
            self.state = 'IDLE'
            return

        if self.state != 'DATA':
            return

        if ptype == 'DATA WRITE' and not self.is_read:
            b = pdata
            if self.expect_ctrl:
                co, dc = (b >> 7) & 1, (b >> 6) & 1
                if b & 0x3F:
                    self._warn(ss, es, 'Control byte 0x%02X has non-zero reserved bits' % b)
                self._end_payload(ss)
                self.co, self.dc = co, dc
                if self.ctrl_first_seen is None:
                    self.ctrl_first_seen = (co, dc)
                self._ann(ss, es, ANN_CTRL, 'Control: Co=%d D/C=%d (%s)' % (co, dc, 'data' if dc else 'command'),
                          'Co=%d D/C=%d' % (co, dc), 'CTL')
                self.expect_ctrl = False
                return
            if self.dc:
                self.run_pos_seen = True
                self._data_byte(b, ss, es)
            else:
                self._command_byte(b, ss, es)
            if self.co:
                if self.dc:
                    self._flush_run()
                self.expect_ctrl = True

    def decode(self, ss, es, data):
        ptype, pdata = data
        if ptype in ('BYTE', 'IDLE', 'RESET', 'CS', 'BUSY'):
            self._decode_spi(ss, es, ptype, pdata)
        else:
            self._decode_i2c(ss, es, ptype, pdata)


class Decoder(_Core, srd.Decoder):
    api_version = 3
    id = 'ssd1327'
    name = 'SSD1327'
    longname = 'Solomon Systech SSD1327 16-gray OLED controller-driver (I2C)'
    desc = ('Decode the control bytes, commands and display data of an SSD1327 '
            '(e.g. 1.5" 128 x 128 grayscale OLED modules) on I2C, addresses 0x3C / 0x3D.')
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['ssd1327']
    tags = ['Display', 'IC']

    annotations = (
        ('control', 'Control byte'),
        ('command', 'Command'),
        ('data', 'Display data'),
        ('read', 'Read'),
        ('status', 'Status'),
        ('warning', 'Warning'),
    )
    annotation_rows = (
        ('data',     'Data',     (ANN_CTRL, ANN_CMD, ANN_DATA, ANN_READ)),
        ('status',   'Status',   (ANN_STATUS,)),
        ('warnings', 'Warnings', (ANN_WARNING,)),
    )

    def __init__(self):
        self.reset()


class SpiDecoder(_Core, srd.Decoder):
    api_version = 3
    id = 'ssd1327_spi'
    name = 'SSD1327 (SPI)'
    longname = 'Solomon Systech SSD1327 16-gray OLED controller-driver (4-wire SPI)'
    desc = ('Decode the commands and display data of an SSD1327 on 4-wire SPI: stacked on display_spi '
            '(D/C, optional RES).')
    license = 'gplv2+'
    inputs = ['display_spi']
    outputs = ['ssd1327_spi']
    tags = ['Display', 'IC']

    annotations = Decoder.annotations
    annotation_rows = Decoder.annotation_rows

    def __init__(self):
        self.reset()
