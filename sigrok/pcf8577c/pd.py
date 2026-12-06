import sigrokdecode as srd

ADDRS = {0x3A}

SEGMENTS = 32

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
    id = 'pcf8577c'
    name = 'PCF8577C'
    longname = 'PCF8577C 32/64-segment LCD direct/duplex driver'
    desc = 'Decode PCF8577C I2C control byte and segment data transactions.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['pcf8577c']
    tags = ['IC', 'Display', 'LCD']

    annotations = (
        ('cmd',     'Control byte'),
        ('data',    'Segment data'),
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
        self.reset()

    def reset(self):
        self.state    = 'IDLE'
        self.addr     = None
        self.ctrl     = None
        self.databuf  = []
        self.rawbuf   = []
        self.ss_block = None
        self.ss       = None
        self.es       = None

    def start(self):
        self.out_ann = self.register(srd.OUTPUT_ANN)
        self.out_python = self.register(srd.OUTPUT_PYTHON)

    def _warn(self, ss, es, msg):
        self.put(ss, es, self.out_ann, [ANN_WARNING, [msg, _warn_tag(msg)]])

    @staticmethod
    def _lit(reg, value, duplex):
        """Lit segment numbers of one segment byte register (bit 0 = lowest segment of the byte)."""
        base = 8 * (reg >> 1)
        segs = ['S%d' % (base + i + 1) for i in range(8) if value & (1 << i)]
        label = ('BP%d' % (1 + (reg & 1))) if duplex else ('A' if reg % 2 == 0 else 'B')
        return '%s:%s' % (label, ','.join(segs) if segs else '-')

    def _decode_control(self, byte, ss, es):
        mode = (byte >> 7) & 1
        bank = (byte >> 6) & 1
        sbv = byte & 0x3F
        sub = (sbv >> 3) & 7
        reg = sbv & 7
        self.ctrl = (mode, bank, sbv)
        drive = 'duplex' if mode else 'direct'
        shown = 'BP1+BP2' if mode else 'bank %s' % ('B' if bank else 'A')
        long = 'Control 0x%02X: %s drive, %s displayed, subaddress %d, register %d' % (byte, drive, shown, sub, reg)
        self.put(ss, es, self.out_ann, [ANN_CMD, [long, 'Ctrl %s %s dev%d r%d' % (drive, shown, sub, reg), 'Ctrl 0x%02X' % byte]])
        if mode and sub >= 4:
            self._warn(ss, es, 'Subaddress %d undefined in duplex mode (A2 pin is BP2, V5 undefined)' % sub)

    def _finish_transaction(self):
        if self.state not in ('GET_CTRL', 'GET_DATA'):
            return
        ss, es = self.ss_block, self.es
        if self.ctrl is None:
            return
        mode, bank, sbv = self.ctrl
        if not self.databuf:
            self._warn(ss, es, 'Control byte only: MODE/BANK change, segment data unchanged')
            self.put(ss, es, self.out_ann, [ANN_DATA, ['Control only, data unchanged', 'No data', 'ctrl']])
            return
        step = 1 if mode else 2
        parts = []
        lit = []
        v = sbv
        for b in self.databuf:
            reg = v & 7
            parts.append('d%d.r%d=0x%02X' % ((v >> 3) & 7, reg, b))
            lit.append(self._lit(reg, b, bool(mode)))
            v = (v + step) & 0x3F
        long = 'Segment data @SBV 0x%02X: %s [%s]' % (sbv, ' '.join(parts), ' '.join(lit))
        short = '0x%02X' % self.databuf[0] if len(self.databuf) == 1 else 'data[%d]' % len(self.databuf)
        self.put(ss, es, self.out_ann, [ANN_DATA, [long, 'Seg data[%d] @0x%02X' % (len(self.databuf), sbv), short]])
        capacity = 64 if mode else 32
        if len(self.databuf) > capacity:
            self._warn(ss, es, 'Too many segment bytes: %d > %d the cascade of 8 devices accepts' % (len(self.databuf), capacity))

    def decode(self, ss, es, data):
        ptype, pdata = data
        self.ss, self.es = ss, es

        if ptype in ('START', 'START REPEAT'):
            self._finish_transaction()
            self.ctrl    = None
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
                self._warn(ss, es, 'PCF8577C is write-only; saw a read access (R/W = 1)')
                self.state = 'IDLE'
            else:
                self.state = 'GET_CTRL'

        elif ptype == 'DATA WRITE':
            byte = pdata
            if self.state in ('GET_CTRL', 'GET_DATA'):
                self.rawbuf.append(byte)
            if self.state == 'GET_CTRL':
                self._decode_control(byte, ss, es)
                self.state = 'GET_DATA'
            elif self.state == 'GET_DATA':
                self.databuf.append(byte)

        elif ptype == 'DATA READ':
            if self.addr in ADDRS and self.state != 'GET_ADDR':
                self._warn(ss, es, 'PCF8577C is write-only; saw DATA READ')

        elif ptype == 'STOP':
            self._finish_transaction()
            self.state   = 'IDLE'
            self.ctrl    = None
            self.databuf = []
