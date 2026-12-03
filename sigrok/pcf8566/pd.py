import sigrokdecode as srd

ADDRS = {0x3E, 0x3F}

COLUMNS = 24

MODE_NAMES = {0: '1:4', 1: 'static', 2: '1:2', 3: '1:3'}
MODE_BACKPLANES = {0: 4, 1: 1, 2: 2, 3: 3}
COLUMNS_PER_BYTE = {1: 8, 2: 4, 3: 3, 4: 2}
BIAS_NAMES = {0: '1/3 bias', 1: '1/2 bias'}
BLINK_FREQ = {0: 'off', 1: '~2 Hz', 2: '~1 Hz', 3: '~0.5 Hz'}

# 7-segment glyphs in the default 1:4 wiring (bits a c b DP f e g d).
SEVEN_SEG = {0xED: '0', 0x60: '1', 0xA7: '2', 0xE3: '3', 0x6A: '4',
             0xCB: '5', 0xCF: '6', 0xE0: '7', 0xEF: '8', 0xEB: '9',
             0x00: ' ', 0x02: '-'}
SEG_DP = 0x10

ANN_CMD = 0
ANN_DATA = 1
ANN_WARNING = 2


def _warn_tag(msg):
    """Short (<= 5 char) tag for a warning message, used as the narrow-zoom tier."""
    m = msg.lower()
    if 'chip id' in m or 'device id' in m:
        return 'ID?'
    if 'address' in m:
        return 'ADDR?'
    if any(k in m for k in ('length', 'byte', 'short', 'missing', 'expected', 'no data', 'empty')):
        return 'LEN?'
    if any(k in m for k in ('unknown', 'unexpected', 'invalid', 'undefined', 'reserved', 'out of range')):
        return 'BAD?'
    return 'WARN'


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
        while n < len(text) and (text[n].isalnum() or text[n] in '_\u2192'):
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
    id = 'pcf8566'
    name = 'PCF8566'
    longname = 'PCF8566 24x4 universal LCD segment driver'
    desc = 'Decode PCF8566 I2C command-stream transactions.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['pcf8566']
    tags = ['IC', 'Display', 'LCD']

    annotations = (
        ('cmd',     'Command'),
        ('data',    'Display data'),
        ('warning', 'Warning'),
    )
    annotation_rows = (
        ('data',     'Data',     (ANN_CMD, ANN_DATA)),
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
                if data[0] == ANN_DATA:
                    self._mirror_python(ss, es)
        super().put(ss, es, out, data)

    def _mirror_python(self, ss, es):
        """OUTPUT_PYTHON mirror of each transaction-level data annotation:
        ('REG_READ' | 'REG_WRITE', (register, bytes)), or
        ('I2C_READ' | 'I2C_WRITE', (address, bytes)) for chips without a register pointer."""
        out_py = self.__dict__.get('out_python')
        if out_py is None or self.__dict__.get('_py_span') == (ss, es):
            return
        self._py_span = (ss, es)
        try:
            buf = bytes(b & 0xFF for b in getattr(self, 'rawbuf', None) or getattr(self, 'databuf', None) or ())
        except TypeError:
            return
        rw = 'READ' if getattr(self, 'is_read', False) else 'WRITE'
        reg = getattr(self, 'reg_ptr', None)
        if reg is None:
            reg = getattr(self, 'reg_byte', None)
        if reg is not None:
            super().put(ss, es, out_py, ('REG_' + rw, (reg, buf)))
        else:
            super().put(ss, es, out_py, ('I2C_' + rw, (getattr(self, 'addr', None), buf)))

    def __init__(self):
        self.backplanes = 4  # power-on default: 1:4 multiplex
        self.reset()

    def reset(self):
        self.state    = 'IDLE'
        self.addr     = None
        self.cmds     = []
        self.databuf  = []
        self.rawbuf   = []
        self.pointer  = 0
        self.ss_block = None
        self.ss       = None
        self.es       = None

    def start(self):
        self.out_ann = self.register(srd.OUTPUT_ANN)
        self.out_python = self.register(srd.OUTPUT_PYTHON)

    def _warn(self, ss, es, msg):
        self.put(ss, es, self.out_ann, [ANN_WARNING, [msg, _warn_tag(msg)]])

    def _decode_command(self, raw):
        """Return (long text, short text, warning or None) for a 7-bit opcode."""
        if raw & 0x60 == 0x40:
            lp = (raw >> 4) & 1
            e = (raw >> 3) & 1
            b = (raw >> 2) & 1
            m = raw & 3
            self.backplanes = MODE_BACKPLANES[m]
            return ('Mode set: %s, %s, display %s%s' % (
                        MODE_NAMES[m], BIAS_NAMES[b], 'on' if e else 'off', ', power-saving' if lp else ''),
                    'Mode %s' % MODE_NAMES[m], None)
        if raw & 0x60 == 0x00:
            ptr = raw & 0x1F
            self.pointer = ptr
            warn = None if ptr < COLUMNS else 'Data pointer %d out of range (0-23)' % ptr
            return ('Load data pointer: %d' % ptr, 'Ptr %d' % ptr, warn)
        if raw & 0x60 == 0x20:
            return ('Reserved command 0x%02X' % raw, 'Rsvd', 'Reserved command 0x%02X' % raw)
        if raw & 0x78 == 0x60:
            return ('Device select: subaddress %d' % (raw & 7), 'Dev %d' % (raw & 7), None)
        if raw & 0x78 == 0x70:
            alt = (raw >> 2) & 1
            return ('Blink: %s%s' % (BLINK_FREQ[raw & 3], ', alternate bank' if alt else ''),
                    'Blink %s' % BLINK_FREQ[raw & 3], None)
        if raw & 0x7C == 0x78:
            return ('Bank select: input %d, output %d' % ((raw >> 1) & 1, raw & 1),
                    'Bank %d/%d' % ((raw >> 1) & 1, raw & 1), None)
        return ('Reserved command 0x%02X' % raw, 'Rsvd', 'Reserved command 0x%02X' % raw)

    @staticmethod
    def _glyph(byte):
        g = SEVEN_SEG.get(byte & ~SEG_DP & 0xFF)
        if g is None:
            return '?'
        return g + ('.' if byte & SEG_DP else '')

    def _finish_transaction(self):
        if self.state not in ('GET_CMD', 'GET_DATA'):
            return
        ss, es = self.ss_block, self.es
        if self.databuf:
            cpb = COLUMNS_PER_BYTE[self.backplanes]
            hexes = ' '.join('0x%02X' % b for b in self.databuf)
            dlong = 'Display data @%d: %s' % (self.pointer, hexes)
            if self.backplanes == 4:
                dlong += ' "%s"' % ''.join(self._glyph(b) for b in self.databuf)
            dshort = '0x%02X' % self.databuf[0] if len(self.databuf) == 1 else 'data[%d]' % len(self.databuf)
            self.put(ss, es, self.out_ann, [ANN_DATA, [dlong, 'Data[%d]' % len(self.databuf), dshort]])
            end = self.pointer + len(self.databuf) * cpb
            if end > COLUMNS:
                self._warn(ss, es, 'Display data overflows the 24-column RAM (%d columns from %d)' % (
                    len(self.databuf) * cpb, self.pointer))
            self.pointer = end % COLUMNS

    def decode(self, ss, es, data):
        ptype, pdata = data
        self.ss, self.es = ss, es

        if ptype in ('START', 'START REPEAT'):
            self._finish_transaction()
            self.cmds    = []
            self.databuf = []
            self.rawbuf  = []
            self.ss_block = ss
            self.state    = 'GET_ADDR'

        elif ptype in ('ADDRESS READ', 'ADDRESS WRITE'):
            addr = pdata
            if addr not in ADDRS:
                self.state = 'IDLE'
                return
            self.addr = addr
            if ptype == 'ADDRESS READ':
                self._warn(ss, es, 'PCF8566 is write-only; saw a read access (R/W = 1)')
                self.state = 'IDLE'
            else:
                self.state = 'GET_CMD'

        elif ptype == 'DATA WRITE':
            byte = pdata
            if self.state in ('GET_CMD', 'GET_DATA'):
                self.rawbuf.append(byte)
            if self.state == 'GET_CMD':
                text, short, warn = self._decode_command(byte & 0x7F)
                cont = byte & 0x80
                text += ' (C=1, more commands)' if cont else ' (C=0, last command)'
                self.put(ss, es, self.out_ann, [ANN_CMD, [text, short]])
                if warn:
                    self._warn(ss, es, warn)
                self.cmds.append(byte & 0x7F)
                if not cont:
                    self.state = 'GET_DATA'
            elif self.state == 'GET_DATA':
                self.databuf.append(byte)

        elif ptype == 'DATA READ':
            if self.addr in ADDRS and self.state != 'GET_ADDR':
                self._warn(ss, es, 'PCF8566 is write-only; saw DATA READ')

        elif ptype == 'STOP':
            self._finish_transaction()
            self.state   = 'IDLE'
            self.cmds    = []
            self.databuf = []
