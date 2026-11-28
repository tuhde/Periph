import struct

import sigrokdecode as srd

ADDRS = {0x61}

COMMANDS = {
    0x0010: 'START', 0x0104: 'STOP', 0x4600: 'INTERVAL', 0x0202: 'DATA_READY',
    0x0300: 'READ_MEASUREMENT', 0x5306: 'ASC', 0x5204: 'FRC', 0x5403: 'TEMP_OFFSET',
    0x5102: 'ALTITUDE', 0xD100: 'FIRMWARE', 0xD304: 'SOFT_RESET',
}

ANN_COMMAND = 0
ANN_DATA    = 1
ANN_WARNING = 2

T_READ = 0.003   # s, minimum delay between a command and its response read


def _name(cmd):
    return COMMANDS.get(cmd, 'command 0x%04X' % cmd)


def crc8(data):
    crc = 0xFF
    for b in data:
        crc ^= b
        for _ in range(8):
            crc = ((crc << 1) ^ 0x31) & 0xFF if crc & 0x80 else (crc << 1) & 0xFF
    return crc


def decode_measurement(words):
    """Decode six words into CO2 (ppm), temperature (C) and humidity (%RH)."""
    raw = struct.pack('>6H', *words)
    co2, t, rh = struct.unpack('>3f', raw)
    return {'co2_ppm': co2, 'temperature_c': t, 'humidity_rh': rh}


def describe_argument(cmd, v):
    """Return (text, range_ok) for a command argument."""
    if cmd == 0x0010:
        if v == 0:
            return 'START: continuous measurement, no pressure compensation', True
        return 'START: continuous measurement, ambient pressure %d mbar' % v, 700 <= v <= 1400
    if cmd == 0x4600:
        return 'INTERVAL = %d s' % v, 2 <= v <= 1800
    if cmd == 0x5306:
        return 'ASC = %s' % {0: 'off', 1: 'on'}.get(v, '0x%04X' % v), v in (0, 1)
    if cmd == 0x5204:
        return 'FRC = %d ppm' % v, 400 <= v <= 2000
    if cmd == 0x5403:
        return 'TEMP_OFFSET = %.2f K' % (v / 100.0), True
    if cmd == 0x5102:
        return 'ALTITUDE = %d m' % v, True
    return '%s = 0x%04X' % (_name(cmd), v), True


def describe_response(cmd, w):
    if cmd == 0x0202:
        return 'DATA_READY: %s' % ('data ready' if w == 1 else 'not ready')
    if cmd == 0x4600:
        return 'INTERVAL: %d s' % w
    if cmd == 0x5306:
        return 'ASC: %s' % ('on' if w == 1 else 'off')
    if cmd == 0x5204:
        return 'FRC: %d ppm' % w
    if cmd == 0x5403:
        return 'TEMP_OFFSET: %.2f K' % (w / 100.0)
    if cmd == 0x5102:
        return 'ALTITUDE: %d m' % w
    if cmd == 0xD100:
        return 'FIRMWARE: %d.%d' % (w >> 8, w & 0xFF)
    return '%s: 0x%04X' % (_name(cmd), w)


class Decoder(srd.Decoder):
    api_version = 3
    id = 'scd30'
    name = 'SCD30'
    longname = 'Sensirion SCD30 CO2 sensor module'
    desc = 'Decode SCD30 I2C commands, arguments, responses and measurements.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['scd30']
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
        self.command = None       # last 16-bit command written
        self.command_end = None   # sample number at the end of that command write
        self.ready = False        # last data-ready status was 1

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
                self._warn('Write of %d byte (a command has 2)' % len(f), 'SHORT')
            return
        cmd = (f[0] << 8) | f[1]
        name = _name(cmd)
        self.command = cmd
        self.command_end = self.es
        if len(f) == 2:
            text = {0x0104: 'STOP: stop continuous measurement',
                    0xD304: 'SOFT_RESET: restart the module (2 s)'}.get(cmd, '%s (read pointer)' % name)
            self._put(ANN_COMMAND, [text, name, 'C%04X' % cmd], ('COMMAND', (cmd, None)))
            if cmd == 0x0104:
                self.ready = False
            return
        if len(f) < 5:
            self._warn('%s: argument incomplete (%d bytes)' % (name, len(f) - 2), 'SHORT')
            return
        v = (f[2] << 8) | f[3]
        text, ok = describe_argument(cmd, v)
        crc_ok = crc8(f[2:4]) == f[4]
        if not crc_ok:
            text += ', CRC ERROR'
            self._warn('%s: argument CRC 0x%02X, expected 0x%02X' % (name, f[4], crc8(f[2:4])), 'CRC')
        if not ok:
            if cmd == 0x4600:
                self._warn('Interval %d s outside 2-1800 s' % v, 'RANGE')
            else:
                self._warn('%s argument %d out of range' % (name, v), 'RANGE')
        if len(f) > 5:
            text += ' (+%d extra bytes)' % (len(f) - 5)
        self._put(ANN_COMMAND, [text, '%s=%d' % (name, v), 'C%04X' % cmd], ('COMMAND', (cmd, v)))

    def _finish_read(self):
        d = self.databuf
        if not d:
            return
        cmd = self.command
        if self.samplerate and self.command_end is not None:
            dt = (self.ss_block - self.command_end) / float(self.samplerate)
            if dt < T_READ:
                self._warn('Read %.2f ms after the command (>= 3 ms required)' % (dt * 1000), 'tREAD')
        words, crc_ok = [], True
        for i in range(0, len(d) - 2, 3):
            words.append((d[i] << 8) | d[i + 1])
            if crc8(d[i:i + 2]) != d[i + 2]:
                crc_ok = False
        if not crc_ok:
            self._warn('CRC error in the response to %s' % _name(cmd if cmd is not None else 0), 'CRC')
        py = ('READ', (cmd, words))
        if cmd == 0x0300:
            if not self.ready:
                self._warn('Measurement read without a preceding data-ready status of 1', 'NOT READY')
            self.ready = False
            if len(words) == 6:
                m = decode_measurement(words)
                text = 'MEASUREMENT: CO2 %.1f ppm, %.2f C, %.2f %%RH, CRC %s' % (
                    m['co2_ppm'], m['temperature_c'], m['humidity_rh'], 'OK' if crc_ok else 'ERROR')
                self._put(ANN_DATA, [text, 'CO2 %.0f ppm' % m['co2_ppm'], 'M'], py)
                if crc_ok:
                    m['crc_ok'] = True
                    self.put(self.ss_block, self.es, self.out_python, ('MEASUREMENT', m))
                return
        if cmd is None or not words:
            self._put(ANN_DATA, ['Read %s' % ' '.join('%02X' % b for b in d), 'R'], py)
            return
        if cmd == 0x0202:
            self.ready = words[0] == 1
        text = describe_response(cmd, words[0])
        if len(words) > 1:
            text += ' (+%d words)' % (len(words) - 1)
        if not crc_ok:
            text += ', CRC ERROR'
        self._put(ANN_DATA, [text, '%s %04X' % (_name(cmd), words[0]), 'R%04X' % cmd], py)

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
            if self.state != 'GET_ADDR' or pdata not in ADDRS:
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
