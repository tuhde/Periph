import struct

import sigrokdecode as srd

ADDRESS = 0x69

# pointer: (name, maximum response words; None = write-only)
POINTERS = {
    0x0010: ('START_MEASUREMENT', None),
    0x0104: ('STOP_MEASUREMENT', None),
    0x0202: ('READ_DATA_READY', 1),
    0x0300: ('READ_MEASURED_VALUES', 20),
    0x8004: ('AUTO_CLEANING_INTERVAL', 2),
    0x5607: ('START_FAN_CLEANING', None),
    0xD025: ('ARTICLE_CODE', 16),
    0xD033: ('SERIAL_NUMBER', 16),
    0xD304: ('RESET', None),
}

VALUE_NAMES = ('pm1_0', 'pm2_5', 'pm4_0', 'pm10', 'nc0_5', 'nc1_0', 'nc2_5', 'nc4_0', 'nc10',
               'typical_size_um')
SAMPLING_INTERVAL = 1.0

ANN_COMMAND = 0
ANN_DATA    = 1
ANN_WARNING = 2


def _name(ptr):
    return POINTERS[ptr][0] if ptr in POINTERS else 'pointer 0x%04X' % ptr


def crc8(data):
    crc = 0xFF
    for b in data:
        crc ^= b
        for _ in range(8):
            crc = ((crc << 1) ^ 0x31) & 0xFF if crc & 0x80 else (crc << 1) & 0xFF
    return crc


def split_words(data):
    """Split word+CRC triplets; return (words, crc_ok, incomplete)."""
    words, ok = [], True
    for i in range(0, len(data) - 2, 3):
        words.append((data[i] << 8) | data[i + 1])
        if crc8(data[i:i + 2]) != data[i + 2]:
            ok = False
    return words, ok, len(data) % 3 != 0


def words_to_bytes(words):
    out = []
    for w in words:
        out += [w >> 8, w & 0xFF]
    return bytes(out)


def decode_values(words):
    """Convert up to 20 words to the measured floats (pairs of words, big-endian)."""
    raw = words_to_bytes(words)
    n = len(raw) // 4
    return list(struct.unpack('>%df' % n, raw[:4 * n]))


def describe_values(values):
    v = dict(zip(VALUE_NAMES, values))
    parts = []
    if len(values) >= 4:
        parts.append('PM1.0 %.1f PM2.5 %.1f PM4.0 %.1f PM10 %.1f ug/m3'
                     % (v['pm1_0'], v['pm2_5'], v['pm4_0'], v['pm10']))
    if len(values) >= 9:
        parts.append('NC0.5 %.1f NC1.0 %.1f NC2.5 %.1f NC4.0 %.1f NC10 %.1f 1/cm3'
                     % (v['nc0_5'], v['nc1_0'], v['nc2_5'], v['nc4_0'], v['nc10']))
    if len(values) >= 10:
        parts.append('size %.2f um' % v['typical_size_um'])
    if not parts:
        parts.append(' '.join('%.2f' % x for x in values))
    return 'MEASURED_VALUES: ' + ', '.join(parts), v


def describe_string(words):
    raw = words_to_bytes(words)
    end = raw.find(b'\x00')
    if end >= 0:
        raw = raw[:end]
    return ''.join(chr(b) if 32 <= b < 127 else '?' for b in raw)


class Decoder(srd.Decoder):
    api_version = 3
    id = 'sps30'
    name = 'SPS30'
    longname = 'Sensirion SPS30 particulate matter sensor'
    desc = 'Decode SPS30 I2C pointer commands, measured values, cleaning interval and identity strings.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['sps30']
    tags = ['IC', 'Sensor']

    annotations = (
        ('command', 'Command'),
        ('data',    'Data'),
        ('warning', 'Warning'),
    )
    annotation_rows = (
        ('data',     'Data',     (ANN_COMMAND, ANN_DATA)),
        ('warnings', 'Warnings', (ANN_WARNING,)),
    )

    def __init__(self):
        self.reset()

    def reset(self):
        self.samplerate = None
        self.state = 'IDLE'
        self.is_read = False
        self.databuf = []
        self.ss_block = None
        self.pointer = None          # last pointer written
        self.measuring = None        # None = unknown (not tracked across captures)
        self.last_values_read = None  # sample number of the last 0x0300 read

    def metadata(self, key, value):
        if key == srd.SRD_CONF_SAMPLERATE:
            self.samplerate = value

    def start(self):
        self.out_ann = self.register(srd.OUTPUT_ANN)
        self.out_python = self.register(srd.OUTPUT_PYTHON)

    def _put(self, cls, texts, py=None):
        self.put(self.ss_block, self.es, self.out_ann, [cls, texts])
        if py is not None:
            self.put(self.ss_block, self.es, self.out_python, py)

    def _warn(self, msg, tag):
        self._put(ANN_WARNING, [msg, tag])

    def _finish_write(self):
        f = self.databuf
        if len(f) < 2:
            if f:
                self._warn('Write of %d byte (a pointer has 2)' % len(f), 'SHORT')
            return
        ptr = (f[0] << 8) | f[1]
        name = _name(ptr)
        self.pointer = ptr
        words, crc_ok, incomplete = split_words(f[2:])
        if incomplete:
            self._warn('%s: data word incomplete (%d bytes)' % (name, len(f) - 2), 'SHORT')
        if not crc_ok:
            self._warn('%s: data CRC error' % name, 'CRC')
        py = ('COMMAND', (ptr, words))

        if ptr == 0x0010:
            self.measuring = True
            if words:
                mode = words[0] >> 8
                fmt = 'float output' if mode == 0x03 else 'unknown format 0x%02X' % mode
                text = 'START_MEASUREMENT: %s' % fmt
                if mode != 0x03:
                    self._warn('START_MEASUREMENT: output format 0x%02X (0x03 = float expected)' % mode, 'FMT?')
            else:
                text = 'START_MEASUREMENT: argument missing'
                self._warn('START_MEASUREMENT without the 0x03 0x00 argument', 'ARG?')
            self._put(ANN_COMMAND, [text + ('' if crc_ok else ', CRC ERROR'), 'START', 'S'], py)
            return
        if ptr in (0x0104, 0xD304):
            self.measuring = False
            self.last_values_read = None
            self._put(ANN_COMMAND, [name, 'STOP' if ptr == 0x0104 else 'RESET', 'P' if ptr == 0x0104 else 'R'], py)
            return
        if ptr == 0x5607:
            if self.measuring is False:
                self._warn('START_FAN_CLEANING while the measurement is stopped (measurement mode only)', 'IDLE')
            self._put(ANN_COMMAND, ['START_FAN_CLEANING (10 s)', 'CLEAN', 'FC'], py)
            return
        if ptr == 0x8004 and len(words) >= 2:
            seconds = (words[0] << 16) | words[1]
            text = 'AUTO_CLEANING_INTERVAL = %d s%s' % (seconds, ' (disabled)' if seconds == 0 else '')
            if not crc_ok:
                text += ', CRC ERROR'
            self._put(ANN_COMMAND, [text, 'INTERVAL %d' % seconds, 'CI='], py)
            return
        if words:
            text = '%s = %s' % (name, ' '.join('0x%04X' % w for w in words))
            if not crc_ok:
                text += ', CRC ERROR'
            self._put(ANN_COMMAND, [text, name, 'W%04X' % ptr], py)
            return
        self._put(ANN_COMMAND, ['Set pointer %s (0x%04X)' % (name, ptr), name, 'P%04X' % ptr], py)

    def _finish_read(self):
        d = self.databuf
        if not d:
            return
        ptr = self.pointer
        words, crc_ok, incomplete = split_words(d)
        py = ('READ', (ptr, words))
        if ptr is None or not words:
            self._put(ANN_DATA, ['Read %s' % ' '.join('%02X' % b for b in d), 'Read', 'R'], py)
            return
        name = _name(ptr)
        if not crc_ok:
            self._warn('CRC error in the response to %s' % name, 'CRC')
        if incomplete:
            self._warn('%s: response word incomplete (%d bytes)' % (name, len(d)), 'SHORT')
        max_words = POINTERS[ptr][1] if ptr in POINTERS else None
        if max_words is not None and len(words) > max_words:
            self._warn('%s: read of %d bytes (at most %d documented)' % (name, len(d), 3 * max_words), 'LEN?')
            words = words[:max_words]
        crc_note = '' if crc_ok else ', CRC ERROR'

        if ptr == 0x0202:
            ready = (words[0] & 0xFF) == 0x01
            self._put(ANN_DATA, ['DATA_READY: %s%s' % ('new data' if ready else 'not ready', crc_note),
                                 'READY %d' % int(ready), 'R1' if ready else 'R0'], py)
            return
        if ptr == 0x0300:
            if self.samplerate and self.last_values_read is not None:
                dt = (self.ss_block - self.last_values_read) / float(self.samplerate)
                if dt < SAMPLING_INTERVAL:
                    self._warn('READ_MEASURED_VALUES %.3f s after the previous read (one sample per 1 s)' % dt,
                               'RATE')
            self.last_values_read = self.ss_block
            values = decode_values(words)
            text, named = describe_values(values)
            short = 'PM2.5 %.1f' % named['pm2_5'] if 'pm2_5' in named else 'VALUES'
            self._put(ANN_DATA, [text + crc_note, short, 'MV'], py)
            if crc_ok and len(values) == 10:
                self.put(self.ss_block, self.es, self.out_python, ('MEASUREMENT', named))
            return
        if ptr == 0x8004 and len(words) >= 2:
            seconds = (words[0] << 16) | words[1]
            self._put(ANN_DATA, ['AUTO_CLEANING_INTERVAL: %d s%s' % (seconds, crc_note),
                                 'INTERVAL %d' % seconds, 'CI'], py)
            return
        if ptr in (0xD025, 0xD033):
            s = describe_string(words)
            label = 'ARTICLE_CODE' if ptr == 0xD025 else 'SERIAL_NUMBER'
            self._put(ANN_DATA, ['%s: "%s"%s' % (label, s, crc_note), s or label,
                                 'AC' if ptr == 0xD025 else 'SN'], py)
            return
        self._put(ANN_DATA, ['%s: %s%s' % (name, ' '.join('0x%04X' % w for w in words), crc_note),
                             name, 'R%04X' % ptr], py)

    def _finish_transaction(self):
        if self.state not in ('GET_DATA_WRITE', 'GET_DATA_READ') or self.ss_block is None:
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
            self.is_read = False
            self.ss_block = ss
            self.state = 'GET_ADDR'
        elif ptype in ('ADDRESS READ', 'ADDRESS WRITE'):
            if self.state != 'GET_ADDR' or pdata != ADDRESS:
                self.state = 'IDLE'
                return
            self.is_read = ptype == 'ADDRESS READ'
            self.state = 'GET_DATA_READ' if self.is_read else 'GET_DATA_WRITE'
        elif ptype == 'DATA WRITE' and self.state == 'GET_DATA_WRITE':
            self.databuf.append(pdata)
        elif ptype == 'DATA READ' and self.state == 'GET_DATA_READ':
            self.databuf.append(pdata)
        elif ptype == 'STOP':
            self._finish_transaction()
            self.state = 'IDLE'
            self.databuf = []
