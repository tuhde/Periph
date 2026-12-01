import sigrokdecode as srd

ADDRESS = 0x58
GENERAL_CALL = 0x00
GENERAL_CALL_RESET = 0x06

# command: (name, maximum measurement duration in s, response words)
COMMANDS = {
    0x2003: ('INIT_AIR_QUALITY', 0.010, 0),
    0x2008: ('MEASURE_AIR_QUALITY', 0.012, 2),
    0x2015: ('GET_BASELINE', 0.010, 2),
    0x201E: ('SET_BASELINE', 0.010, 0),
    0x2061: ('SET_HUMIDITY', 0.010, 0),
    0x2032: ('MEASURE_TEST', 0.220, 1),
    0x202F: ('GET_FEATURE_SET', 0.010, 1),
    0x2050: ('MEASURE_RAW', 0.025, 2),
    0x3682: ('GET_SERIAL_ID', 0.0005, 3),
}

MEASURE_INTERVAL_MIN = 0.8
MEASURE_INTERVAL_MAX = 1.2
SELF_TEST_PASSED = 0xD400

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


def describe_parameters(cmd, words):
    """Return the text for a command's parameter words."""
    if cmd == 0x2061 and len(words) == 1:
        if words[0] == 0:
            return 'SET_HUMIDITY = off (0x0000)'
        return 'SET_HUMIDITY = %.3f g/m3 (0x%04X)' % (words[0] / 256.0, words[0])
    if cmd == 0x201E and len(words) == 2:
        return 'SET_BASELINE: TVOC 0x%04X, CO2eq 0x%04X' % (words[0], words[1])
    return '%s = %s' % (_name(cmd), ' '.join('0x%04X' % w for w in words))


def describe_response(cmd, words):
    """Return the text for a response to cmd."""
    if cmd == 0x2008 and len(words) == 2:
        return 'AIR_QUALITY: CO2eq %d ppm, TVOC %d ppb' % (words[0], words[1])
    if cmd == 0x2015 and len(words) == 2:
        return 'BASELINE: CO2eq 0x%04X, TVOC 0x%04X' % (words[0], words[1])
    if cmd == 0x2050 and len(words) == 2:
        return 'RAW: H2 %d, ethanol %d' % (words[0], words[1])
    if cmd == 0x2032:
        w = words[0]
        return 'SELF_TEST: %s (0x%04X)' % ('passed' if w == SELF_TEST_PASSED else 'FAILED', w)
    if cmd == 0x202F:
        w = words[0]
        return 'FEATURE_SET: 0x%04X (product type %d, version 0x%02X)' % (w, w >> 12, w & 0xFF)
    if cmd == 0x3682 and len(words) == 3:
        return 'SERIAL_ID: 0x%012X' % ((words[0] << 32) | (words[1] << 16) | words[2])
    return '%s: %s' % (_name(cmd), ' '.join('0x%04X' % w for w in words))


class Decoder(srd.Decoder):
    api_version = 3
    id = 'sgp30'
    name = 'SGP30'
    longname = 'Sensirion SGP30 gas sensor'
    desc = 'Decode SGP30 I2C commands, parameters and TVOC / CO2eq responses.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['sgp30']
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
        self.addr = None
        self.is_read = False
        self.databuf = []
        self.ss_block = None
        self.command = None        # last 16-bit command written
        self.command_end = None    # sample number at the end of that command write
        self.last_measure = None   # sample number of the last Measure_air_quality write
        self.initialised = False   # Init_air_quality seen since power-up / soft reset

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

    def _seconds(self, samples):
        return samples / float(self.samplerate)

    def _check_command(self, cmd):
        if cmd == 0x2008:
            if self.samplerate and self.last_measure is not None:
                dt = self._seconds(self.ss_block - self.last_measure)
                if not MEASURE_INTERVAL_MIN <= dt <= MEASURE_INTERVAL_MAX:
                    self._warn('MEASURE_AIR_QUALITY interval %.3f s (the algorithm needs 1 s)' % dt, 'INTERVAL')
            self.last_measure = self.ss_block
        elif cmd == 0x201E and not self.initialised:
            self._warn('SET_BASELINE without a preceding INIT_AIR_QUALITY', 'ORDER')
        elif cmd == 0x2032 and self.initialised:
            self._warn('MEASURE_TEST after INIT_AIR_QUALITY (production test only)', 'ORDER')
        if cmd == 0x2003:
            self.initialised = True

    def _finish_general_call(self):
        f = self.databuf
        if f == [GENERAL_CALL_RESET]:
            self.initialised = False
            self.last_measure = None
            self._put(ANN_COMMAND, ['SOFT_RESET (general call 0x06, all devices)', 'SOFT_RESET', 'R'],
                      ('SOFT_RESET', None))

    def _finish_write(self):
        f = self.databuf
        if len(f) < 2:
            if f:
                self._warn('Write of %d byte (a command has 2)' % len(f), 'SHORT')
            return
        cmd = (f[0] << 8) | f[1]
        name = _name(cmd)
        self._check_command(cmd)
        self.command = cmd
        self.command_end = self.es
        params = f[2:]
        if not params:
            self._put(ANN_COMMAND, [name, 'C%04X' % cmd], ('COMMAND', (cmd, [])))
            return
        words, crc_ok = [], True
        for i in range(0, len(params) - 2, 3):
            words.append((params[i] << 8) | params[i + 1])
            if crc8(params[i:i + 2]) != params[i + 2]:
                crc_ok = False
        if len(params) % 3:
            self._warn('%s: parameter incomplete (%d bytes)' % (name, len(params)), 'SHORT')
        text = describe_parameters(cmd, words)
        if not crc_ok:
            text += ', CRC ERROR'
            self._warn('%s: parameter CRC error' % name, 'CRC')
        self._put(ANN_COMMAND, [text, name, 'C%04X' % cmd], ('COMMAND', (cmd, words)))

    def _finish_read(self):
        d = self.databuf
        if not d:
            return
        cmd = self.command
        if self.samplerate and self.command_end is not None and cmd in COMMANDS:
            t_meas = COMMANDS[cmd][1]
            dt = self._seconds(self.ss_block - self.command_end)
            if dt < t_meas:
                self._warn('Read %.2f ms after %s (>= %g ms required)' % (dt * 1000, _name(cmd), t_meas * 1000),
                           'tMEAS')
        words, crc_ok = [], True
        for i in range(0, len(d) - 2, 3):
            words.append((d[i] << 8) | d[i + 1])
            if crc8(d[i:i + 2]) != d[i + 2]:
                crc_ok = False
        if not crc_ok:
            self._warn('CRC error in the response to %s' % _name(cmd if cmd is not None else 0), 'CRC')
        py = ('READ', (cmd, words))
        if cmd is None or not words:
            self._put(ANN_DATA, ['Read %s' % ' '.join('%02X' % b for b in d), 'R'], py)
            return
        text = describe_response(cmd, words)
        expected = COMMANDS[cmd][2] if cmd in COMMANDS else 1
        if expected and len(words) > expected:
            text += ' (+%d words)' % (len(words) - expected)
        if not crc_ok:
            text += ', CRC ERROR'
        self._put(ANN_DATA, [text, '%s %04X' % (_name(cmd), words[0]), 'R%04X' % cmd], py)
        if cmd == 0x2008 and len(words) >= 2 and crc_ok:
            self.put(self.ss_block, self.es, self.out_python,
                     ('AIR_QUALITY', {'co2eq_ppm': words[0], 'tvoc_ppb': words[1], 'crc_ok': True}))

    def _finish_transaction(self):
        if self.state not in ('GET_DATA_WRITE', 'GET_DATA_READ') or self.ss_block is None:
            return
        if self.addr == GENERAL_CALL:
            if not self.is_read:
                self._finish_general_call()
        elif self.is_read:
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
            if self.state != 'GET_ADDR' or pdata not in (ADDRESS, GENERAL_CALL):
                self.state = 'IDLE'
                return
            self.addr = pdata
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
