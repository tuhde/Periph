import sigrokdecode as srd

ADDRS = {0x10}

BAND_NAMES = {0: '87.5-108 MHz', 1: '76-108 MHz', 2: '76-90 MHz', 3: 'reserved'}
BAND_BASE_KHZ = {0: 87500, 1: 76000, 2: 76000, 3: 76000}
SPACE_NAMES = {0: '200 kHz', 1: '100 kHz', 2: '50 kHz', 3: 'reserved'}
SPACE_KHZ = {0: 200, 1: 100, 2: 50, 3: 100}

# Registers reached by position in the stream: writes start at 0x02, reads at 0x0A.
WRITE_START = 0x02
READ_START = 0x0A

REG_NAMES = {
    0x00: 'DEVICEID', 0x01: 'CHIPID', 0x02: 'POWERCFG', 0x03: 'CHANNEL',
    0x04: 'SYSCONFIG1', 0x05: 'SYSCONFIG2', 0x06: 'SYSCONFIG3', 0x07: 'TEST1',
    0x08: 'TEST2', 0x09: 'BOOTCONFIG', 0x0A: 'STATUSRSSI', 0x0B: 'READCHAN',
    0x0C: 'RDSA', 0x0D: 'RDSB', 0x0E: 'RDSC', 0x0F: 'RDSD',
}

ANN_REG_WRITE = 0
ANN_REG_READ = 1
ANN_WARNING = 2
# Conformance annotations (specs/testing_framework.md); text is the literal
# check name specs/comms/si4703_timing.conf matches against.
ANN_POWERUP_START = 3
ANN_POWERUP_DONE = 4
ANN_XTAL_START = 5
ANN_XTAL_DONE = 6
ANN_STATUS = 7


def _freq_mhz(band, space, chan):
    return (BAND_BASE_KHZ.get(band, 87500) + chan * SPACE_KHZ.get(space, 100)) / 1000.0


def _flags(raw, table):
    return ','.join(n for m, n in table if raw & m) or '-'


def _decode_powercfg(raw):
    flags = _flags(raw, ((0x8000, 'DSMUTE'), (0x4000, 'DMUTE'), (0x2000, 'MONO'), (0x0800, 'RDSM'),
                         (0x0400, 'SKMODE'), (0x0200, 'SEEKUP'), (0x0100, 'SEEK'),
                         (0x0040, 'DISABLE'), (0x0001, 'ENABLE')))
    return 'POWERCFG 0x%04X [%s]' % (raw, flags)


def _decode_channel(raw, band, space):
    chan = raw & 0x03FF
    return 'CHANNEL 0x%04X TUNE=%d CHAN=%d -> %.2f MHz' % (raw, (raw >> 15) & 1, chan,
                                                             _freq_mhz(band, space, chan))


def _decode_sysconfig1(raw):
    flags = _flags(raw, ((0x8000, 'RDSIEN'), (0x4000, 'STCIEN'), (0x1000, 'RDS'), (0x0400, 'AGCD')))
    return ('SYSCONFIG1 0x%04X [%s] DE=%s BLNDADJ=%d GPIO3=%d GPIO2=%d GPIO1=%d'
            % (raw, flags, '50us' if raw & 0x0800 else '75us', (raw >> 6) & 3,
               (raw >> 4) & 3, (raw >> 2) & 3, raw & 3))


def _decode_sysconfig2(raw):
    band, space = (raw >> 6) & 3, (raw >> 4) & 3
    return ('SYSCONFIG2 0x%04X SEEKTH=%d BAND=%s SPACE=%s VOLUME=%d'
            % (raw, (raw >> 8) & 0xFF, BAND_NAMES[band], SPACE_NAMES[space], raw & 0x0F))


def _decode_sysconfig3(raw):
    return ('SYSCONFIG3 0x%04X SMUTER=%d SMUTEA=%d VOLEXT=%d SKSNR=%d SKCNT=%d'
            % (raw, (raw >> 14) & 3, (raw >> 12) & 3, (raw >> 8) & 1, (raw >> 4) & 0x0F, raw & 0x0F))


def _decode_test1(raw):
    return 'TEST1 0x%04X [%s]' % (raw, _flags(raw, ((0x8000, 'XOSCEN'), (0x4000, 'AHIZEN'))))


def _decode_statusrssi(raw):
    flags = _flags(raw, ((0x8000, 'RDSR'), (0x4000, 'STC'), (0x2000, 'SF/BL'), (0x1000, 'AFCRL'),
                         (0x0800, 'RDSS'), (0x0100, 'ST')))
    return 'STATUSRSSI 0x%04X [%s] BLERA=%d RSSI=%d dBuV' % (raw, flags, (raw >> 9) & 3, raw & 0xFF)


def _decode_readchan(raw, band, space):
    chan = raw & 0x03FF
    return ('READCHAN 0x%04X BLERB=%d BLERC=%d BLERD=%d READCHAN=%d -> %.2f MHz'
            % (raw, (raw >> 14) & 3, (raw >> 12) & 3, (raw >> 10) & 3, chan, _freq_mhz(band, space, chan)))


def _decode_chipid(raw):
    dev = (raw >> 6) & 0x0F
    return ('CHIPID 0x%04X REV=%d DEV=%s FIRMWARE=%d'
            % (raw, (raw >> 10) & 0x3F, {1: 'Si4702', 9: 'Si4703'}.get(dev, str(dev)), raw & 0x3F))


def _ascii_pair(raw):
    def c(b):
        return chr(b) if 0x20 <= b < 0x7F else '.'
    return c(raw >> 8) + c(raw & 0xFF)


def _warn_tag(msg):
    m = msg.lower()
    if 'odd' in m or 'byte' in m:
        return 'LEN?'
    if 'stc' in m or 'tune' in m or 'seek' in m:
        return 'BUSY?'
    if 'past' in m or 'register' in m:
        return 'REG?'
    return 'WARN'


def _with_short(strings):
    strings = list(strings)
    if len(strings) >= 3 or not strings:
        return strings
    first = strings[0]
    words = first.split()
    for cand in (' '.join(words[:2]).rstrip(':,'), words[0] if words else ''):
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
    id = 'si4703'
    name = 'Si4703'
    longname = 'Si4702/Si4703 FM radio tuner'
    desc = 'Decode Si4702/Si4703 I2C fixed-pointer register block writes/reads.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['si4703']
    tags = ['IC', 'Radio']

    annotations = (
        ('reg-write', 'Register write'),
        ('reg-read', 'Register read'),
        ('warning', 'Warning'),
        ('powerup-start', 'Power-up: ENABLE written'),
        ('powerup-done', 'Power-up: first TUNE/SEEK'),
        ('xtal-startup-start', 'Crystal start-up: XOSCEN written'),
        ('xtal-startup-done', 'Crystal start-up: ENABLE written'),
        ('status', 'Status'),
    )
    annotation_rows = (
        ('data', 'Data', (ANN_REG_WRITE, ANN_REG_READ)),
        ('status', 'Status', (ANN_STATUS,)),
        ('timing', 'Timing', (ANN_POWERUP_START, ANN_POWERUP_DONE, ANN_XTAL_START, ANN_XTAL_DONE)),
        ('warnings', 'Warnings', (ANN_WARNING,)),
    )

    def put(self, ss, es, out, data):
        if out == self.out_ann:
            tiered = self.__dict__.get('_tiered')
            if tiered is None:
                tiered = self._tiered = {
                    c for rid, _t, classes in self.annotation_rows
                    if rid not in ('timing', 'warnings') for c in classes}
            if data[0] in tiered:
                data = [data[0], _with_short(data[1])]
                self._mirror_python(ss, es)
        super().put(ss, es, out, data)

    def _mirror_python(self, ss, es):
        """OUTPUT_PYTHON mirror of each transaction-level data annotation:
        ('I2C_READ' | 'I2C_WRITE', (address, bytes)) - there is no register pointer."""
        out_py = self.__dict__.get('out_python')
        if out_py is None or self.__dict__.get('_py_span') == (ss, es):
            return
        self._py_span = (ss, es)
        try:
            buf = bytes(b & 0xFF for b in getattr(self, 'databuf', None) or ())
        except TypeError:
            return
        rw = 'READ' if getattr(self, 'is_read', False) else 'WRITE'
        super().put(ss, es, out_py, ('I2C_' + rw, (getattr(self, 'addr', None), buf)))

    def __init__(self):
        self.reset()

    def reset(self):
        self.state = 'IDLE'
        self.is_read = False
        self.addr = None
        self.databuf = []
        self.ss_block = None
        # BAND/SPACE last written (reset defaults), used to interpret CHANNEL/READCHAN.
        self.last_band = 0
        self.last_space = 0
        self.last_stc = False
        self.powerup_pending = False
        self.xtal_pending = False
        self.enabled = False

    def start(self):
        self.out_ann = self.register(srd.OUTPUT_ANN)
        self.out_python = self.register(srd.OUTPUT_PYTHON)

    def _warn(self, ss, es, msg):
        self.put(ss, es, self.out_ann, [ANN_WARNING, [msg, _warn_tag(msg)]])

    def _emit(self, ann_idx, ss, es, texts):
        self.put(ss, es, self.out_ann, [ann_idx, texts])

    def _finish_transaction(self):
        if not self.databuf:
            return
        words = [(self.databuf[i] << 8) | self.databuf[i + 1] for i in range(0, len(self.databuf) - 1, 2)]
        if len(self.databuf) % 2:
            self._warn(self.ss_block, self.es, 'Odd byte count %d, trailing byte dropped' % len(self.databuf))
        ss, es = self.ss_block, self.es
        lines = []

        if self.is_read:
            for i, raw in enumerate(words):
                reg = (READ_START + i) & 0x0F
                if reg == 0x0A:
                    lines.append(_decode_statusrssi(raw))
                    self.last_stc = bool(raw & 0x4000)
                    state = ['seek/tune complete' if raw & 0x4000 else 'busy' if self.enabled else 'idle']
                    if raw & 0x2000:
                        state.append('band limit / seek failed')
                    state.append('stereo' if raw & 0x0100 else 'mono')
                    state.append('RDS ready' if raw & 0x8000 else '')
                    self._emit(ANN_STATUS, ss, es, ['Status: %s, RSSI %d dBuV' % (', '.join(x for x in state if x), raw & 0xFF),
                                                    'RSSI %d' % (raw & 0xFF)])
                elif reg == 0x0B:
                    lines.append(_decode_readchan(raw, self.last_band, self.last_space))
                elif reg == 0x01:
                    lines.append(_decode_chipid(raw))
                elif reg in (0x0C, 0x0D, 0x0E, 0x0F):
                    lines.append('%s = 0x%04X ("%s")' % (REG_NAMES[reg], raw, _ascii_pair(raw)))
                else:
                    lines.append('%s (0x%02X) = 0x%04X' % (REG_NAMES[reg], reg, raw))
            self._emit(ANN_REG_READ, ss, es, ['Read: %s' % ' | '.join(lines), 'R %d words' % len(words)])
            return

        for i, raw in enumerate(words):
            reg = WRITE_START + i
            if reg == 0x02:
                lines.append(_decode_powercfg(raw))
                enabled = bool(raw & 0x0001) and not raw & 0x0040
                if enabled and not self.enabled and not raw & 0x0100:
                    # ENABLE written: start of the power-up window (>= 110 ms before the first TUNE/SEEK).
                    self.powerup_pending = True
                    self._emit(ANN_POWERUP_START, ss, es,
                               ['powerup_start: ENABLE written', 'powerup_start', 'PU▶'])
                    if self.xtal_pending:
                        self.xtal_pending = False
                        self._emit(ANN_XTAL_DONE, ss, es,
                                   ['xtal_startup_done: ENABLE written', 'xtal_startup_done', 'XT✓'])
                self.enabled = enabled
                if raw & 0x0100 and self.last_stc:
                    self._warn(ss, es, 'SEEK set while STC is still set')
                if raw & 0x0100 and self.powerup_pending:
                    self.powerup_pending = False
                    self._emit(ANN_POWERUP_DONE, ss, es,
                               ['powerup_done: first TUNE/SEEK', 'powerup_done', 'PU✓'])
            elif reg == 0x03:
                lines.append(_decode_channel(raw, self.last_band, self.last_space))
                if raw & 0x8000 and self.last_stc:
                    self._warn(ss, es, 'TUNE set while STC is still set')
                if raw & 0x8000 and self.powerup_pending:
                    self.powerup_pending = False
                    self._emit(ANN_POWERUP_DONE, ss, es,
                               ['powerup_done: first TUNE/SEEK', 'powerup_done', 'PU✓'])
            elif reg == 0x04:
                lines.append(_decode_sysconfig1(raw))
            elif reg == 0x05:
                lines.append(_decode_sysconfig2(raw))
                self.last_band, self.last_space = (raw >> 6) & 3, (raw >> 4) & 3
            elif reg == 0x06:
                lines.append(_decode_sysconfig3(raw))
            elif reg == 0x07:
                lines.append(_decode_test1(raw))
                if raw & 0x8000:
                    # XOSCEN written: start of the crystal start-up window (>= 500 ms before ENABLE).
                    self.xtal_pending = True
                    self._emit(ANN_XTAL_START, ss, es,
                               ['xtal_startup_start: XOSCEN written', 'xtal_startup_start', 'XT▶'])
            else:
                self._warn(ss, es, 'Write reaches register 0x%02X (past TEST1)' % reg)
                break
        self._emit(ANN_REG_WRITE, ss, es, ['Write: %s' % ' | '.join(lines), 'W %d words' % len(words)])

    def decode(self, ss, es, data):
        ptype, pdata = data
        self.ss, self.es = ss, es

        if ptype in ('START', 'START REPEAT'):
            self._finish_transaction()
            self.databuf = []
            self.is_read = False
            self.ss_block = ss
            self.state = 'GET_ADDR'
        elif ptype in ('ADDRESS READ', 'ADDRESS WRITE'):
            if pdata not in ADDRS:
                self.state = 'IDLE'
                return
            self.addr = pdata
            self.is_read = (ptype == 'ADDRESS READ')
            self.databuf = []
            self.state = 'GET_DATA_READ' if self.is_read else 'GET_DATA_WRITE'
        elif ptype == 'DATA WRITE':
            if self.state == 'GET_DATA_WRITE':
                self.databuf.append(pdata)
        elif ptype == 'DATA READ':
            if self.state == 'GET_DATA_READ':
                self.databuf.append(pdata)
        elif ptype == 'STOP':
            if self.state in ('GET_DATA_WRITE', 'GET_DATA_READ'):
                self._finish_transaction()
            self.state = 'IDLE'
            self.databuf = []
