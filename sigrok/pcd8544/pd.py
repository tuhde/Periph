import sigrokdecode as srd

COLUMNS = 84
BANKS = 6

ANN_CMD     = 0
ANN_DATA    = 1
ANN_STATUS  = 2
ANN_WARNING = 3

DISPLAY_MODES = {0x08: ('Display blank', 'BLANK'), 0x09: ('All segments on', 'ALLON'),
                 0x0C: ('Normal mode', 'NORM'), 0x0D: ('Inverse video', 'INV')}
TEMP_MV_PER_K = (1, 9, 17, 24)


def vlcd(vop):
    """LCD voltage in volts at room temperature; VOP 0 switches the generator off."""
    return 3.06 + vop * 0.06


class Decoder(srd.Decoder):
    api_version = 3
    id = 'pcd8544'
    name = 'PCD8544'
    longname = 'Philips PCD8544 LCD controller-driver (SPI)'
    desc = ('Decode the commands and display data of a PCD8544 monochrome LCD controller (Nokia 5110) on SPI: '
            'stacked on display_spi (with D/C on its D/C# channel), or on spi to list the raw bytes.')
    license = 'gplv2+'
    inputs = ['display_spi', 'spi']
    outputs = ['pcd8544']
    tags = ['Display', 'IC']

    annotations = (
        ('command', 'Command'),
        ('data', 'Display data'),
        ('status', 'Status'),
        ('warning', 'Warning'),
    )
    annotation_rows = (
        ('data',     'Data',     (ANN_CMD, ANN_DATA)),
        ('status',   'Status',   (ANN_STATUS,)),
        ('warnings', 'Warnings', (ANN_WARNING,)),
    )

    def __init__(self):
        self.reset()

    def reset(self):
        self.res_ss = None
        self.run = bytearray()
        self.run_ss = None
        self.run_es = None
        self.run_pos = None
        self._chip_reset()

    def _chip_reset(self):
        self.extended = False
        self.vertical = False
        self.bank = 0
        self.col = 0

    def start(self):
        self.out_ann = self.register(srd.OUTPUT_ANN)
        self.out_python = self.register(srd.OUTPUT_PYTHON)

    # ---- helpers ---------------------------------------------------------------------

    def _ann(self, ss, es, cls, *strings):
        self.put(ss, es, self.out_ann, [cls, list(strings)])

    def _warn(self, ss, es, msg, tag):
        self._ann(ss, es, ANN_WARNING, msg, tag)

    def _py(self, ss, es, kind, value):
        self.put(ss, es, self.out_python, (kind, value))

    # ---- command decoding -------------------------------------------------------------

    def _decode(self, code, ss, es):
        """Return (long, medium, short) text for a command byte, or None if the code is reserved."""
        if code == 0x00:
            return 'NOP', 'NOP', 'NOP'
        if 0x20 <= code <= 0x27:
            power_down = bool(code & 4)
            self.vertical = bool(code & 2)
            self.extended = bool(code & 1)
            if power_down:
                self._ann(ss, es, ANN_STATUS, 'Power-down', 'PD')
            return ('Function set: %s, %s addressing, %s instruction set' % (
                'power-down' if power_down else 'active', 'vertical' if self.vertical else 'horizontal',
                'extended' if self.extended else 'basic'),
                'Function set H=%d' % self.extended, 'FUNC')
        if self.extended:
            if 0x04 <= code <= 0x07:
                return ('Temperature control TC%d (about %d mV/K)' % (code & 3, TEMP_MV_PER_K[code & 3]),
                        'TC %d' % (code & 3), 'TC')
            if 0x10 <= code <= 0x17:
                bs = code & 7
                return 'Bias system BS%d (1/%d bias)' % (bs, 11 - bs), 'Bias %d' % bs, 'BIAS'
            if code >= 0x80:
                vop = code & 0x7F
                volts = 'generator off' if vop == 0 else 'VLCD %.2f V' % vlcd(vop)
                return 'Set VOP %d (%s)' % (vop, volts), 'VOP %d' % vop, 'VOP'
            return None
        if code in DISPLAY_MODES:
            text, short = DISPLAY_MODES[code]
            self._ann(ss, es, ANN_STATUS, text, short)
            return 'Display control: %s' % text.lower(), text, short
        if 0x40 <= code <= 0x47:
            self.bank = code & 7
            if self.bank >= BANKS:
                self._warn(ss, es, 'Y address %d above %d' % (self.bank, BANKS - 1), 'Y?')
            return 'Set Y address: bank %d' % self.bank, 'Y %d' % self.bank, 'Y'
        if code >= 0x80:
            self.col = code & 0x7F
            if self.col >= COLUMNS:
                self._warn(ss, es, 'X address %d above %d' % (self.col, COLUMNS - 1), 'X?')
            return 'Set X address: column %d' % self.col, 'X %d' % self.col, 'X'
        return None

    def _command_byte(self, code, ss, es):
        text = self._decode(code, ss, es)
        if text is None:
            self._ann(ss, es, ANN_CMD, 'Reserved command 0x%02X' % code, '0x%02X?' % code, '?')
            self._warn(ss, es, 'Reserved command code 0x%02X (H=%d)' % (code, self.extended), 'RSVD?')
            return
        self._ann(ss, es, ANN_CMD, '0x%02X: %s' % (code, text[0]), text[1], text[2])
        self._py(ss, es, 'COMMAND', (code, text[0]))

    # ---- data run ---------------------------------------------------------------------

    def _data_byte(self, value, ss, es):
        if not self.run:
            self.run_ss = ss
            self.run_pos = (self.bank, self.col)
        self.run.append(value)
        self.run_es = es
        if self.vertical:
            self.bank += 1
            if self.bank >= BANKS:
                self.bank = 0
                self.col = (self.col + 1) % COLUMNS
        else:
            self.col += 1
            if self.col >= COLUMNS:
                self.col = 0
                self.bank = (self.bank + 1) % BANKS

    def _flush_run(self):
        if not self.run:
            return
        data = bytes(self.run)
        bank, col = self.run_pos
        head = ' '.join('%02X' % b for b in data[:8]) + (' ...' if len(data) > 8 else '')
        self._ann(self.run_ss, self.run_es, ANN_DATA,
                  'RAM write from bank %d col %d (%d bytes): %s' % (bank, col, len(data), head),
                  'b%d c%d %d B' % (bank, col, len(data)),
                  '%d B' % len(data))
        self._py(self.run_ss, self.run_es, 'DATA', (bank, col, data))
        self.run = bytearray()

    # ---- input ------------------------------------------------------------------------

    def decode(self, ss, es, data):
        ptype = data[0]
        if ptype == 'BYTE':             # display_spi: (D/C, MOSI, MISO)
            dc, value, _miso = data[1]
            if dc:
                self._data_byte(value, ss, es)
            else:
                self._flush_run()
                self._command_byte(value, ss, es)
        elif ptype == 'IDLE':
            self._flush_run()
        elif ptype == 'RESET':
            if data[1]:
                self._flush_run()
                self.res_ss = ss
            elif self.res_ss is not None:
                self._ann(self.res_ss, ss, ANN_STATUS, 'RES low', 'RES')
                self.res_ss = None
                self._chip_reset()
        elif ptype == 'DATA':           # spi: ('DATA', mosi, miso) - D/C is not known
            mosi = data[1]
            if mosi is not None:
                self._ann(ss, es, ANN_DATA, 'Byte 0x%02X (D/C unknown)' % mosi, '0x%02X' % mosi, '%02X' % mosi)
                self._py(ss, es, 'BYTE', mosi)
