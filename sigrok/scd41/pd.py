import sigrokdecode as srd

ADDRS = {0x62}

# command: (name, execution time in s)
COMMANDS = {
    0x21B1: ('START_PERIODIC', 0.0),
    0xEC05: ('READ_MEASUREMENT', 0.001),
    0x3F86: ('STOP_PERIODIC', 0.5),
    0x241D: ('SET_TEMP_OFFSET', 0.001),
    0x2318: ('GET_TEMP_OFFSET', 0.001),
    0x2427: ('SET_ALTITUDE', 0.001),
    0x2322: ('GET_ALTITUDE', 0.001),
    0xE000: ('SET_AMBIENT_PRESSURE', 0.001),
    0x362F: ('FORCED_RECALIBRATION', 0.4),
    0x2416: ('SET_ASC', 0.001),
    0x2313: ('GET_ASC', 0.001),
    0x21AC: ('START_LOW_POWER_PERIODIC', 0.0),
    0xE4B8: ('DATA_READY', 0.001),
    0x3615: ('PERSIST_SETTINGS', 0.8),
    0x3682: ('SERIAL_NUMBER', 0.001),
    0x3639: ('SELF_TEST', 10.0),
    0x3632: ('FACTORY_RESET', 1.2),
    0x3646: ('REINIT', 0.02),
    0x219D: ('MEASURE_SINGLE_SHOT', 5.0),
    0x2196: ('MEASURE_SINGLE_SHOT_RHT_ONLY', 0.05),
}

# commands accepted while a periodic measurement runs
ALLOWED_RUNNING = {0xEC05, 0xE4B8, 0x3F86, 0xE000}

SEND_TEXT = {
    0x21B1: 'START_PERIODIC: periodic measurement, a sample every 5 s',
    0x21AC: 'START_LOW_POWER_PERIODIC: low-power periodic measurement, about every 30 s',
    0x3F86: 'STOP_PERIODIC: return to idle (500 ms)',
    0x3615: 'PERSIST_SETTINGS: store settings in the EEPROM (800 ms)',
    0x3632: 'FACTORY_RESET: reset EEPROM settings and calibration history (1.2 s)',
    0x3646: 'REINIT: reload settings from the EEPROM (20 ms)',
    0x219D: 'MEASURE_SINGLE_SHOT: on-demand CO2, temperature and humidity (5 s)',
    0x2196: 'MEASURE_SINGLE_SHOT_RHT_ONLY: on-demand temperature and humidity, CO2 reads 0 (50 ms)',
}

ANN_COMMAND = 0
ANN_DATA    = 1
ANN_WARNING = 2


def _name(cmd):
    return COMMANDS[cmd][0] if cmd in COMMANDS else 'command 0x%04X' % cmd


def crc8(data):
    crc = 0xFF
    for b in data:
        crc ^= b
        for _ in range(8):
            crc = ((crc << 1) ^ 0x31) & 0xFF if crc & 0x80 else (crc << 1) & 0xFF
    return crc


def decode_measurement(words):
    """Decode three words into CO2 (ppm), temperature (C) and humidity (%RH)."""
    return {
        'co2_ppm': words[0],
        'temperature_c': -45.0 + 175.0 * words[1] / 65536.0,
        'humidity_rh': 100.0 * words[2] / 65536.0,
    }


def describe_argument(cmd, v):
    """Return the text for a command argument."""
    if cmd == 0x241D:
        return 'SET_TEMP_OFFSET = %.2f K' % (175.0 * v / 65536.0)
    if cmd == 0x2427:
        return 'SET_ALTITUDE = %d m' % v
    if cmd == 0xE000:
        return 'SET_AMBIENT_PRESSURE = %d hPa (%d Pa)' % (v, v * 100)
    if cmd == 0x2416:
        return 'SET_ASC = %s' % {0: 'off', 1: 'on'}.get(v, '0x%04X' % v)
    if cmd == 0x362F:
        return 'FORCED_RECALIBRATION to %d ppm' % v
    return '%s = 0x%04X' % (_name(cmd), v)


def describe_response(cmd, words):
    w = words[0]
    if cmd == 0xE4B8:
        return 'DATA_READY: %s (0x%04X)' % ('data ready' if w & 0x07FF else 'not ready', w)
    if cmd == 0x2318:
        return 'TEMP_OFFSET: %.2f K' % (175.0 * w / 65536.0)
    if cmd == 0x2322:
        return 'ALTITUDE: %d m' % w
    if cmd == 0x2313:
        return 'ASC: %s' % ('on' if w else 'off')
    if cmd == 0x362F:
        return 'FRC: failed (0xFFFF)' if w == 0xFFFF else 'FRC: correction %+d ppm' % (w - 0x8000)
    if cmd == 0x3639:
        return 'SELF_TEST: %s' % ('OK' if w == 0 else 'malfunction (0x%04X)' % w)
    if cmd == 0x3682 and len(words) == 3:
        return 'SERIAL_NUMBER: 0x%012X' % ((words[0] << 32) | (words[1] << 16) | words[2])
    return '%s: 0x%04X' % (_name(cmd), w)


class Decoder(srd.Decoder):
    api_version = 3
    id = 'scd41'
    name = 'SCD41'
    longname = 'Sensirion SCD41 CO2 sensor'
    desc = 'Decode SCD41 I2C commands, arguments, responses and measurements.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['scd41']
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
        self.running = False      # a periodic measurement was started and not stopped
        self.shot = None          # (command, end sample) of the last single-shot measurement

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

    def _check_mode(self, cmd):
        if self.running and cmd not in ALLOWED_RUNNING:
            self._warn('%s is not allowed during a periodic measurement' % _name(cmd), 'MODE')

    def _finish_write(self):
        f = self.databuf
        if len(f) < 2:
            if f:
                self._warn('Write of %d byte (a command has 2)' % len(f), 'SHORT')
            return
        cmd = (f[0] << 8) | f[1]
        name = _name(cmd)
        self._check_mode(cmd)
        if self.shot is not None:
            shot_cmd, shot_end = self.shot
            self.shot = None
            if self.samplerate:
                t_exec = COMMANDS[shot_cmd][1]
                dt = (self.ss_block - shot_end) / float(self.samplerate)
                if dt < t_exec:
                    self._warn('%s sent %.2f ms after %s (>= %g ms required)'
                               % (name, dt * 1000, _name(shot_cmd), t_exec * 1000), 'tEXEC')
        if cmd in (0x219D, 0x2196) and len(f) == 2:
            self.shot = (cmd, self.es)
        self.command = cmd
        self.command_end = self.es
        if cmd in (0x21B1, 0x21AC):
            self.running = True
        elif cmd == 0x3F86:
            self.running = False
        if len(f) == 2:
            text = SEND_TEXT.get(cmd, '%s (read pointer)' % name)
            self._put(ANN_COMMAND, [text, name, 'C%04X' % cmd], ('COMMAND', (cmd, None)))
            return
        if len(f) < 5:
            self._warn('%s: argument incomplete (%d bytes)' % (name, len(f) - 2), 'SHORT')
            return
        v = (f[2] << 8) | f[3]
        text = describe_argument(cmd, v)
        if crc8(f[2:4]) != f[4]:
            text += ', CRC ERROR'
            self._warn('%s: argument CRC 0x%02X, expected 0x%02X' % (name, f[4], crc8(f[2:4])), 'CRC')
        if len(f) > 5:
            text += ' (+%d extra bytes)' % (len(f) - 5)
        self._put(ANN_COMMAND, [text, '%s=%d' % (name, v), 'C%04X' % cmd], ('COMMAND', (cmd, v)))

    def _finish_read(self):
        d = self.databuf
        if not d:
            return
        cmd = self.command
        if self.samplerate and self.command_end is not None and cmd in COMMANDS:
            t_exec = COMMANDS[cmd][1]
            dt = (self.ss_block - self.command_end) / float(self.samplerate)
            if dt < t_exec:
                self._warn('Read %.2f ms after %s (>= %g ms required)' % (dt * 1000, _name(cmd), t_exec * 1000),
                           'tEXEC')
        words, crc_ok = [], True
        for i in range(0, len(d) - 2, 3):
            words.append((d[i] << 8) | d[i + 1])
            if crc8(d[i:i + 2]) != d[i + 2]:
                crc_ok = False
        if not crc_ok:
            self._warn('CRC error in the response to %s' % _name(cmd if cmd is not None else 0), 'CRC')
        py = ('READ', (cmd, words))
        if cmd == 0xEC05 and len(words) == 3:
            m = decode_measurement(words)
            text = 'MEASUREMENT: CO2 %d ppm, %.2f C, %.2f %%RH, CRC %s' % (
                m['co2_ppm'], m['temperature_c'], m['humidity_rh'], 'OK' if crc_ok else 'ERROR')
            self._put(ANN_DATA, [text, 'CO2 %d ppm' % m['co2_ppm'], 'M'], py)
            if crc_ok:
                m['crc_ok'] = True
                self.put(self.ss_block, self.es, self.out_python, ('MEASUREMENT', m))
            return
        if cmd is None or not words:
            self._put(ANN_DATA, ['Read %s' % ' '.join('%02X' % b for b in d), 'R'], py)
            return
        if cmd == 0x362F and words[0] == 0xFFFF:
            self._warn('Forced recalibration failed (0xFFFF)', 'FRC')
        text = describe_response(cmd, words)
        expected = 3 if cmd == 0x3682 else 1
        if len(words) > expected:
            text += ' (+%d words)' % (len(words) - expected)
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
