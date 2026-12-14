import sigrokdecode as srd

ADDRS = (0x3C, 0x3D, 0x3E, 0x3F)
COLUMNS = 132
ICON_PAGE = 8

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
    if 'unknown' in m:
        return 'BAD?'
    if 'column' in m:
        return 'COL?'
    return 'WARN'


def cmd_info(code):
    """Return (argument bytes needed, name) for a command byte, or None if it is not an ST7565 / ST7567 command."""
    if code <= 0x0F:
        return 0, 'Set lower column address'
    if code <= 0x1F:
        return 0, 'Set higher column address'
    if code <= 0x27:
        return 0, 'Set regulation ratio'
    if code <= 0x2F:
        return 0, 'Power control'
    if 0x40 <= code <= 0x7F:
        return 0, 'Set start line'
    if code == 0x81:
        return 1, 'Set contrast'
    if code == 0x84:
        return 0, 'Frame inversion'
    if code == 0x85:
        return 1, 'Set N-line inversion'
    if code in (0xA0, 0xA1):
        return 0, 'SEG direction'
    if code in (0xA2, 0xA3):
        return 0, 'Set bias'
    if code in (0xA4, 0xA5):
        return 0, 'All pixels on'
    if code in (0xA6, 0xA7):
        return 0, 'Normal / inverse display'
    if code in (0xAC, 0xAD):
        return code & 1, 'Static indicator'
    if code in (0xAE, 0xAF):
        return 0, 'Display off / on'
    if 0xB0 <= code <= 0xB8:
        return 0, 'Set page address'
    if 0xC0 <= code <= 0xCF:
        return 0, 'COM direction'
    if code == 0xE0:
        return 0, 'Read-modify-write'
    if code == 0xE2:
        return 0, 'Software reset'
    if code == 0xE3:
        return 0, 'NOP'
    if code == 0xEE:
        return 0, 'End'
    if code == 0xF8:
        return 1, 'Set booster level'
    if code == 0xFE:
        return 0, 'Leave extension command set'
    if code == 0xFF:
        return 0, 'Enter extension command set'
    return None


BOOSTER = {0x00: '4x', 0x01: '5x', 0x03: '6x'}


class _Core:
    """Command table, RAM tracker and annotations shared by the SPI and I2C decoders."""

    _cmd_info = staticmethod(cmd_info)   # the uc1701 decoder narrows this per chip

    def put(self, ss, es, out, data):
        if out == self.out_ann and data[0] != ANN_WARNING:
            data = [data[0], _with_short(data[1])]
        super().put(ss, es, out, data)

    def reset(self):
        self.state = 'IDLE'
        self.is_read = False
        self.expect_ctrl = True
        self.co = 0
        self.dc = 0              # D/C of the last control byte (0 command, 1 data)
        self.pend = None         # [code, need, args, ss]
        self.run = bytearray()
        self.run_ss = None
        self.run_es = None
        self.run_pos = None
        self.page = 0
        self.col = 0
        self.extension = False
        self.display_on = None
        self.all_on = False
        self.res_ss = None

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

    def _decode_cmd(self, n, args):
        if self.extension:
            if n == 0x6B:
                return 'High-power mode on'
            if n == 0x64:
                return 'High-power mode off'
            if n != 0xFE:
                return 'Extension command 0x%02X' % n
        if n <= 0x0F:
            self.col = (self.col & 0xF0) | n
            return 'Set lower column address 0x%X (column %d)' % (n, self.col)
        if n <= 0x1F:
            self.col = (self.col & 0x0F) | ((n & 0x0F) << 4)
            return 'Set higher column address 0x%X (column %d)' % (n & 0x0F, self.col)
        if n <= 0x27:
            return 'Set regulation ratio %.1f (RR=%d)' % (3.0 + 0.5 * (n & 7), n & 7)
        if n <= 0x2F:
            return 'Power control: booster %s, regulator %s, follower %s' % tuple(
                'on' if n & bit else 'off' for bit in (4, 2, 1))
        if 0x40 <= n <= 0x7F:
            return 'Set start line %d' % (n & 0x3F)
        if n == 0x81:
            return 'Set contrast %d' % (args[0] & 0x3F) if args else 'Set contrast'
        if n == 0x84:
            return 'Frame inversion (N-line off)'
        if n == 0x85:
            return 'N-line inversion over %d lines' % ((args[0] & 0x1F) + 1) if args else 'Set N-line inversion'
        if n in (0xA0, 0xA1):
            return 'SEG direction %s' % ('reverse' if n & 1 else 'normal')
        if n in (0xA2, 0xA3):
            return 'Set bias 1/%d' % (7 if n & 1 else 9)
        if n in (0xA4, 0xA5):
            self.all_on = bool(n & 1)
            return 'All pixels on' if n & 1 else 'Display follows RAM'
        if n in (0xA6, 0xA7):
            return 'Display %s' % ('inverse' if n & 1 else 'normal')
        if n in (0xAC, 0xAD):
            return 'Static indicator %s' % ('on' if n & 1 else 'off')
        if n in (0xAE, 0xAF):
            self.display_on = bool(n & 1)
            return 'Display %s' % ('on' if n & 1 else 'off')
        if 0xB0 <= n <= 0xB8:
            self.page = n & 0x0F
            return 'Set page address %d%s' % (self.page, ' (icon line)' if self.page == ICON_PAGE else '')
        if 0xC0 <= n <= 0xCF:
            return 'COM direction %s' % ('reverse' if n & 8 else 'normal')
        if n == 0xE0:
            return 'Read-modify-write start'
        if n == 0xE2:
            self.extension = False
            self.col = 0
            self.page = 0
            return 'Software reset'
        if n == 0xE3:
            return 'NOP'
        if n == 0xEE:
            return 'End (leave read-modify-write)'
        if n == 0xF8:
            return 'Set booster level %s' % BOOSTER.get(args[0] & 3, '0x%02X' % args[0]) if args else 'Set booster level'
        if n == 0xFE:
            self.extension = False
            return 'Leave extension command set'
        if n == 0xFF:
            self.extension = True
            return 'Enter extension command set'
        return 'Command 0x%02X' % n

    def _flush_cmd(self, es):
        p = self.pend
        if p is None:
            return
        code, need, args, pss = p
        self.pend = None
        if len(args) < need:
            self._warn(pss, es, 'Missing argument byte for command 0x%02X' % code)
        info = self._cmd_info(code)
        text = self._decode_cmd(code, args)
        raw = '0x%02X' % code + ''.join(' 0x%02X' % a for a in args)
        self._ann(pss, es, ANN_CMD, '%s: %s' % (raw, text), text, info[1] if info else 'Command')
        self._py(pss, es, 'COMMAND', (code, text))
        if code in (0xA4, 0xA5, 0xAE, 0xAF):
            if self.display_on is False and self.all_on:
                self._ann(pss, es, ANN_STATUS, 'Power save', 'PSAVE')
            elif code in (0xAE, 0xAF):
                self._ann(pss, es, ANN_STATUS, 'Display %s' % ('on' if code & 1 else 'off'), 'ON' if code & 1 else 'OFF')

    def _command_byte(self, b, ss, es):
        """One byte of a command stream (A0 low on SPI, or control byte D/C = 0 on I2C)."""
        if self.pend is not None:
            need, args, pss = self.pend[1], self.pend[2], self.pend[3]
            args.append(b)
            if len(args) >= need:
                self._flush_cmd(es)
            return
        info = self._cmd_info(b)
        if info is None and not (self.extension and b in (0x6B, 0x64)):
            self._ann(ss, es, ANN_CMD, 'Unknown command 0x%02X' % b, '0x%02X?' % b, '?')
            self._warn(ss, es, 'Unknown command 0x%02X' % b)
            return
        need = 0 if self.extension else info[0]
        self.pend = [b, need, [], ss]
        if need == 0:
            self._flush_cmd(es)

    # ---- data run ---------------------------------------------------------------------

    def _flush_run(self):
        if not self.run:
            return
        data = bytes(self.run)
        page, col = self.run_pos
        end_col = min(col + len(data) - 1, COLUMNS - 1)
        head = ' '.join('%02X' % b for b in data[:8]) + (' ...' if len(data) > 8 else '')
        self._ann(self.run_ss, self.run_es, ANN_DATA,
                  'RAM write: page %d col %d..%d (%d bytes): %s' % (page, col, end_col, len(data), head),
                  'p%d c%d..%d %d B' % (page, col, end_col, len(data)),
                  'p%d' % page)
        self._py(self.run_ss, self.run_es, 'DATA', (page, col, data))
        self.run = bytearray()

    def _data_byte(self, b, ss, es):
        if not self.run:
            self.run_ss = ss
            self.run_pos = (self.page, self.col)
        if self.col >= COLUMNS:
            self._warn(ss, es, 'Data written past column %d' % (COLUMNS - 1))
        else:
            self.col += 1
        self.run.append(b)
        self.run_es = es

    def _end_payload(self, es):
        self._flush_cmd(es)
        self._flush_run()


class Decoder(_Core, srd.Decoder):
    api_version = 3
    id = 'st7565'
    name = 'ST7565'
    longname = 'Sitronix ST7565 / ST7567 LCD controller-driver (4-wire SPI)'
    desc = ('Decode the commands and display data of an ST7565 / ST7567 monochrome LCD controller on SPI: stacked '
            'on display_spi (with A0 on its D/C# channel), or on spi to list the raw bytes.')
    license = 'gplv2+'
    inputs = ['display_spi', 'spi']
    outputs = ['st7565']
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

    def decode(self, ss, es, data):
        ptype = data[0]
        if ptype == 'BYTE':             # display_spi: (D/C, MOSI, MISO)
            dc, value, _miso = data[1]
            if dc:
                self._flush_cmd(ss)
                self._data_byte(value, ss, es)
            else:
                self._flush_run()
                self._command_byte(value, ss, es)
        elif ptype == 'IDLE':
            # The drivers send every command byte in its own CS window, so a pending argument survives CS high.
            self._flush_run()
        elif ptype == 'RESET':
            if data[1]:
                self.res_ss = ss
            elif self.res_ss is not None:
                self._ann(self.res_ss, ss, ANN_STATUS, 'RES low', 'RES')
                self.res_ss = None
                self.extension = False
                self.pend = None
        elif ptype == 'DATA':           # spi: ('DATA', mosi, miso) - A0 is not known
            mosi = data[1]
            if mosi is not None:
                self._ann(ss, es, ANN_DATA, 'Byte 0x%02X (A0 unknown)' % mosi, '0x%02X' % mosi, '%02X' % mosi)
                self._py(ss, es, 'BYTE', mosi)


class I2cDecoder(_Core, srd.Decoder):
    api_version = 3
    id = 'st7567'
    name = 'ST7567'
    longname = 'Sitronix ST7567A / ST7567S LCD controller-driver (I2C)'
    desc = ('Decode the control bytes, commands, display data and status reads of an ST7567 monochrome LCD '
            'controller on I2C, addresses 0x3C to 0x3F.')
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['st7567']
    tags = ['Display', 'IC']

    annotations = Decoder.annotations
    annotation_rows = Decoder.annotation_rows

    def __init__(self):
        self.reset()

    def decode(self, ss, es, data):
        ptype, pdata = data
        if ptype in ('START', 'START REPEAT'):
            if self.state == 'DATA' and not self.is_read:
                self._end_payload(ss)
            self.state = 'ADDR'
            self.expect_ctrl = True
        elif ptype in ('ADDRESS READ', 'ADDRESS WRITE'):
            if pdata in ADDRS:
                self.is_read = ptype == 'ADDRESS READ'
                self.state = 'DATA'
            else:
                self.state = 'IDLE'
        elif ptype == 'STOP':
            if self.state == 'DATA' and not self.is_read:
                self._end_payload(es)
            self.state = 'IDLE'
        elif self.state != 'DATA':
            return
        elif ptype == 'DATA WRITE' and not self.is_read:
            if self.expect_ctrl:
                self.co, dc = (pdata >> 7) & 1, (pdata >> 6) & 1
                if pdata & 0x3F:
                    self._warn(ss, es, 'Control byte 0x%02X has non-zero reserved bits' % pdata)
                if dc != self.dc:
                    self._end_payload(ss)
                self.dc = dc
                self._ann(ss, es, ANN_CTRL, 'Control: Co=%d D/C=%d (%s)' % (self.co, dc, 'data' if dc else 'command'),
                          'Co=%d D/C=%d' % (self.co, dc), 'CTL')
                self.expect_ctrl = False
                return
            if self.dc:
                self._data_byte(pdata, ss, es)
            else:
                self._command_byte(pdata, ss, es)
            if self.co:
                self.expect_ctrl = True
        elif ptype == 'DATA READ' and self.is_read:
            self._ann(ss, es, ANN_READ, 'Read status 0x%02X' % pdata, 'Status 0x%02X' % pdata, '%02X' % pdata)
            self._py(ss, es, 'STATUS', pdata)
