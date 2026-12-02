import sigrokdecode as srd

ADDRESS = 0x59
GENERAL_CALL = 0x00
GENERAL_CALL_RESET = 0x06

# command: (name, maximum duration in s, response words)
COMMANDS = {
    0x260F: ('MEASURE_RAW', 0.030, 1),
    0x280E: ('SELF_TEST', 0.320, 1),
    0x3615: ('HEATER_OFF', 0.001, 0),
    0x3682: ('GET_SERIAL_NUMBER', 0.001, 3),
}

MEASURE_INTERVAL_MIN = 0.5
SELF_TEST_PASSED = 0xD4
SELF_TEST_FAILED = 0x4B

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
    if cmd == 0x260F and len(words) == 2:
        rh = words[0] * 100.0 / 65535.0
        t = words[1] * 175.0 / 65535.0 - 45.0
        return 'MEASURE_RAW: %.1f %%RH (0x%04X), %.1f C (0x%04X)' % (rh, words[0], t, words[1])
    return '%s = %s' % (_name(cmd), ' '.join('0x%04X' % w for w in words))


def describe_response(cmd, words):
    """Return the text for a response to cmd."""
    if cmd == 0x260F and len(words) == 1:
        return 'VOC_RAW: %d ticks' % words[0]
    if cmd == 0x280E:
        b = words[0] >> 8
        state = 'passed' if b == SELF_TEST_PASSED else ('FAILED' if b == SELF_TEST_FAILED else 'unknown')
        return 'SELF_TEST: %s (0x%02X)' % (state, b)
    if cmd == 0x3682 and len(words) == 3:
        return 'SERIAL_NUMBER: 0x%012X' % ((words[0] << 32) | (words[1] << 16) | words[2])
    return '%s: %s' % (_name(cmd), ' '.join('0x%04X' % w for w in words))


class Decoder(srd.Decoder):
    api_version = 3
    id = 'sgp40'
    name = 'SGP40'
    longname = 'Sensirion SGP40 VOC sensor'
    desc = 'Decode SGP40 I2C commands, compensation parameters and raw VOC signal responses.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['sgp40']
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
        self.last_measure = None   # sample number of the last MEASURE_RAW write
        self.result_read = False   # the result of the last command has been read already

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
        if cmd == 0x260F:
            if self.samplerate and self.last_measure is not None:
                dt = self._seconds(self.ss_block - self.last_measure)
                if dt < MEASURE_INTERVAL_MIN:
                    self._warn('MEASURE_RAW %.3f s after the previous one (>= 0.5 s required)' % dt, 'INTERVAL')
            self.last_measure = self.ss_block

    def _finish_general_call(self):
        f = self.databuf
        if f == [GENERAL_CALL_RESET]:
            self.last_measure = None
            self.command = None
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
        self.result_read = False
        params = f[2:]
        if not params:
            self._put(ANN_COMMAND, [name, 'C%04X' % cmd], ('COMMAND', (cmd, [])))
            return
        if len(params) == 1:
            self._warn('%s: a CRC byte was appended to the command (commands carry no CRC)' % name, 'CMDCRC')
            self._put(ANN_COMMAND, [name + ' + stray byte', name, 'C%04X' % cmd], ('COMMAND', (cmd, [])))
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
                self._warn('Read %.2f ms after %s (>= %g ms required, the sensor NACKs earlier)'
                           % (dt * 1000, _name(cmd), t_meas * 1000), 'tMEAS')
        if self.result_read:
            self._warn('Second read of the result of %s (the data can be read only once)'
                       % _name(cmd if cmd is not None else 0), 'REREAD')
        self.result_read = True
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
        if cmd == 0x260F and len(words) >= 1 and crc_ok:
            self.put(self.ss_block, self.es, self.out_python,
                     ('VOC_RAW', {'voc_raw': words[0], 'crc_ok': True}))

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
