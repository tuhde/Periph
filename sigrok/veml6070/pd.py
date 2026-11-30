import sigrokdecode as srd

ADDR_CMD = 0x38   # command write and LSB read
ADDR_MSB = 0x39   # MSB read (must not be written)
ADDR_ARA = 0x18   # SMBus Alert Response Address
ADDRS = {ADDR_CMD, ADDR_MSB, ADDR_ARA}

IT_NAMES = ('1/2T', '1T', '2T', '4T')

ANN_COMMAND = 0
ANN_UVA     = 1
ANN_ARA     = 2
ANN_WARNING = 3


def decode_command(cmd):
    """Return (text, short, warning or None) for one command byte."""
    ack = bool(cmd & 0x20)
    thd = 145 if cmd & 0x10 else 102
    it = IT_NAMES[(cmd >> 2) & 0x03]
    sd = bool(cmd & 0x01)
    text = 'Command 0x%02X: ACK %s (threshold %d steps), IT %s, %s' % (
        cmd, 'on' if ack else 'off', thd, it, 'shutdown' if sd else 'running')
    warn = None
    if cmd & 0xC0 or not cmd & 0x02:
        warn = 'Reserved command bits invalid in 0x%02X (bits 7:6 must be 0, bit 1 must be 1)' % cmd
    return text, 'CMD 0x%02X' % cmd, warn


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
    id = 'veml6070'
    name = 'VEML6070'
    longname = 'Vishay VEML6070 UVA light sensor'
    desc = 'Decode VEML6070 I2C commands, MSB/LSB UVA reads and Alert Response Address reads.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['veml6070']
    tags = ['IC', 'Sensor', 'Light']

    annotations = (
        ('command', 'Command'),
        ('uva',     'UVA value'),
        ('ara',     'Alert Response Address'),
        ('warning', 'Warning'),
    )
    annotation_rows = (
        ('data',     'Data',     (ANN_COMMAND, ANN_UVA, ANN_ARA)),
        ('warnings', 'Warnings', (ANN_WARNING,)),
    )

    def put(self, ss, es, out, data):
        if out == self.out_ann:
            tiered = self.__dict__.get('_tiered')
            if tiered is None:
                tiered = self._tiered = {
                    c for rid, _title, classes in self.annotation_rows
                    if rid not in ('warnings',) for c in classes}
            if data[0] in tiered:
                data = [data[0], _with_short(data[1])]
                self._mirror_python(ss, es)
        super().put(ss, es, out, data)

    def _mirror_python(self, ss, es):
        """OUTPUT_PYTHON mirror of each transaction-level data annotation:
        ('I2C_READ' | 'I2C_WRITE', (address, bytes)) - the chip has no register pointer."""
        out_py = self.__dict__.get('out_python')
        if out_py is None or self.__dict__.get('_py_span') == (ss, es):
            return
        self._py_span = (ss, es)
        is_read = getattr(self, 'is_read', False)
        try:
            buf = bytes(b & 0xFF for b in (getattr(self, 'databuf', None) if is_read else getattr(self, 'cmd_buf', None)) or ())
        except TypeError:
            return
        super().put(ss, es, out_py, ('I2C_' + ('READ' if is_read else 'WRITE'), (getattr(self, 'addr', None), buf)))

    def __init__(self):
        self.reset()

    def reset(self):
        self.state      = 'IDLE'
        self.addr       = None
        self.is_read    = False
        self.databuf    = []
        self.cmd_buf    = []
        self.ss_block   = None
        self.msb        = None      # pending MSB read from 0x39
        self.msb_ss     = None

    def start(self):
        self.out_ann = self.register(srd.OUTPUT_ANN)
        self.out_python = self.register(srd.OUTPUT_PYTHON)

    def _warn(self, ss, es, msg):
        self.put(ss, es, self.out_ann, [ANN_WARNING, [msg, _warn_tag(msg)]])

    def _finish_read(self):
        buf = self.databuf
        if self.addr == ADDR_ARA:
            if buf:
                resp = buf[0]
                self.put(self.ss_block, self.es, self.out_ann,
                         [ANN_ARA, ['ARA read: response 0x%02X (device 0x%02X), ACK released' % (resp, resp >> 1),
                                    'ARA 0x%02X' % resp]])
            else:
                self.put(self.ss_block, self.es, self.out_ann,
                         [ANN_ARA, ['ARA read: no device alerting', 'ARA none']])
            return
        if not buf:
            return
        if len(buf) != 1:
            self._warn(self.ss_block, self.es, 'Unexpected read length %d (expected 1 byte)' % len(buf))
        if self.addr == ADDR_MSB:
            if self.msb is not None:
                self._warn(self.msb_ss, self.ss_block, 'Missing LSB read from 0x38 after the MSB read')
            self.msb = buf[0]
            self.msb_ss = self.ss_block
            self.put(self.ss_block, self.es, self.out_ann,
                     [ANN_UVA, ['UVA MSB 0x%02X' % buf[0], 'MSB']])
            return
        # LSB read from 0x38
        if self.msb is None:
            self.put(self.ss_block, self.es, self.out_ann,
                     [ANN_UVA, ['UVA LSB 0x%02X' % buf[0], 'LSB']])
            self._warn(self.ss_block, self.es, 'Missing MSB read from 0x39 before the LSB read')
            return
        value = (self.msb << 8) | buf[0]
        self.put(self.msb_ss, self.es, self.out_ann,
                 [ANN_UVA, ['UVA %d steps (0x%04X)' % (value, value), '%d st' % value]])
        self.msb = None

    def _finish_write(self):
        if not self.cmd_buf:
            return
        if self.addr == ADDR_MSB:
            self._warn(self.ss_block, self.es, 'Write to address 0x39 (MSB read address must not be written)')
            return
        if self.addr == ADDR_ARA:
            self._warn(self.ss_block, self.es, 'Write to the Alert Response Address 0x18 (read only)')
            return
        text, short, warn = decode_command(self.cmd_buf[0])
        self.put(self.ss_block, self.es, self.out_ann, [ANN_COMMAND, [text, short]])
        if warn:
            self._warn(self.ss_block, self.es, warn)
        if len(self.cmd_buf) > 1:
            self._warn(self.ss_block, self.es, 'Unexpected extra bytes after the command byte')

    def _finish_transaction(self):
        if self.state not in ('GET_DATA_WRITE', 'GET_DATA_READ'):
            return
        if self.is_read:
            self._finish_read()
        else:
            self._finish_write()

    def decode(self, ss, es, data):
        ptype, pdata = data
        self.ss, self.es = ss, es

        if ptype in ('START', 'START REPEAT'):
            self._finish_transaction()
            self.databuf = []
            self.cmd_buf = []
            self.is_read = False
            self.ss_block = ss
            self.state = 'GET_ADDR'

        elif ptype in ('ADDRESS READ', 'ADDRESS WRITE'):
            if pdata not in ADDRS:
                self.state = 'IDLE'
                return
            self.addr = pdata
            self.is_read = (ptype == 'ADDRESS READ')
            self.state = 'GET_DATA_READ' if self.is_read else 'GET_DATA_WRITE'

        elif ptype == 'DATA WRITE':
            if self.state == 'GET_DATA_WRITE':
                self.cmd_buf.append(pdata)

        elif ptype == 'DATA READ':
            if self.state == 'GET_DATA_READ':
                self.databuf.append(pdata)

        elif ptype == 'STOP':
            self._finish_transaction()
            self.state = 'IDLE'
            self.databuf = []
            self.cmd_buf = []
