"""SSD1309 sigrok decoder: the SSD1306 decoder core with the SSD1309 command differences (see sigrok/ssd1306/pd.py)."""

import sigrokdecode as srd

from ssd1306.pd import (ANN_CMD, ANN_CTRL, ANN_DATA, ANN_READ, ANN_STATUS, ANN_WARNING, SIBLING_ONLY, _Core,
                        cmd_info)

INTERVALS = {0: '5 frames', 1: '64 frames', 2: '128 frames', 3: '256 frames', 4: '2 frames', 5: '3 frames',
             6: '4 frames', 7: '1 frame'}
FRAME_S = 0.020          # two frame periods at the default frame rate (content-scroll spacing)

_CHANGED = {
    0x26: (7, 'Right horizontal scroll setup'), 0x27: (7, 'Left horizontal scroll setup'),
    0x29: (7, 'Vertical and right horizontal scroll setup'), 0x2A: (7, 'Vertical and left horizontal scroll setup'),
    0x2C: (7, 'Right content scroll setup'), 0x2D: (7, 'Left content scroll setup'),
    0xDC: (1, 'Set GPIO'), 0xFD: (1, 'Set command lock'),
}
_NO_PUMP = {0x8D: 'charge pump (the SSD1309 has none: VCC is external)'}


class _Chip(_Core):
    CHIP = 'SSD1309'
    NEEDS_PUMP = False
    SCROLL_SETUPS = (0x26, 0x27, 0x29, 0x2A, 0x2C, 0x2D)
    INTERVALS = INTERVALS
    SIBLINGS = {**SIBLING_ONLY, **_NO_PUMP}

    def reset(self):
        super().reset()
        self.last_content_ss = None
        self.samplerate = getattr(self, 'samplerate', None)

    def _cmd_info(self, code):
        if code in _NO_PUMP:
            return None
        return _CHANGED.get(code) or cmd_info(code)

    def _decode_cmd(self, code, args):
        a = args
        if code in (0x26, 0x27):
            d = 'right' if code == 0x26 else 'left'
            if len(a) == 7:
                return 'Horizontal scroll setup (%s): pages %d..%d, columns %d..%d, interval %s' % (
                    d, a[1] & 7, a[3] & 7, a[5] & 0x7F, a[6] & 0x7F, INTERVALS[a[2] & 7])
            return 'Horizontal scroll setup (%s)' % d
        if code in (0x29, 0x2A):
            d = 'right' if code == 0x29 else 'left'
            if len(a) == 7:
                return ('Vertical + horizontal scroll setup (%s): pages %d..%d, columns %d..%d, interval %s, '
                        '%d row(s) per step, %s' % (d, a[1] & 7, a[3] & 7, a[5] & 0x7F, a[6] & 0x7F, INTERVALS[a[2] & 7],
                                                    a[4] & 0x3F, 'one column per step' if a[0] & 1 else 'no column scroll'))
            return 'Vertical + horizontal scroll setup (%s)' % d
        if code in (0x2C, 0x2D):
            d = 'right' if code == 0x2C else 'left'
            if len(a) == 7:
                return 'Content scroll (%s) one column: pages %d..%d, columns %d..%d' % (
                    d, a[1] & 7, a[3] & 7, a[5] & 0x7F, a[6] & 0x7F)
            return 'Content scroll (%s)' % d
        if code == 0xDC:
            if a:
                return 'GPIO %s' % ('HiZ, input disabled', 'HiZ, input enabled', 'output low', 'output high')[a[0] & 3]
            return 'Set GPIO'
        if code == 0xFD:
            if a:
                return 'Command %s (0x%02X)' % ('lock' if a[0] & 4 else 'unlock', a[0])
            return 'Set command lock'
        if code == 0xDB and a:
            return 'Set VCOMH deselect level 0x%02X%s' % (a[0], '' if not a[0] & ~0x3C else ' (bits outside 5:2 set)')
        return super()._decode_cmd(code, args)

    def _command_byte(self, b, ss, es):
        if self.pend is None and b in (0x2C, 0x2D):
            if (self.samplerate and self.last_content_ss is not None
                    and (ss - self.last_content_ss) / self.samplerate < FRAME_S):
                self._warn(ss, es, 'Content scroll 0x%02X sent less than 2 frame periods after the previous one' % b)
            self.last_content_ss = ss
        super()._command_byte(b, ss, es)

    def metadata(self, key, value):
        if key == srd.SRD_CONF_SAMPLERATE:
            self.samplerate = value


class Decoder(_Chip, srd.Decoder):
    api_version = 3
    id = 'ssd1309'
    name = 'SSD1309'
    longname = 'Solomon Systech SSD1309 OLED controller-driver (I2C)'
    desc = 'Decode the control bytes, commands and display data of an SSD1309 on I2C, addresses 0x3C / 0x3D.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['ssd1309']
    tags = ['Display', 'IC']

    annotations = (
        ('control', 'Control byte'),
        ('command', 'Command'),
        ('data', 'Display data'),
        ('read', 'Read'),
        ('status', 'Status'),
        ('warning', 'Warning'),
    )
    annotation_rows = (
        ('data',     'Data',     (ANN_CTRL, ANN_CMD, ANN_DATA, ANN_READ)),
        ('status',   'Status',   (ANN_STATUS,)),
        ('warnings', 'Warnings', (ANN_WARNING,)),
    )

    def __init__(self):
        self.reset()


class SpiDecoder(_Chip, srd.Decoder):
    api_version = 3
    id = 'ssd1309_spi'
    name = 'SSD1309 (SPI)'
    longname = 'Solomon Systech SSD1309 OLED controller-driver (4-wire SPI)'
    desc = 'Decode the control bytes, commands and display data of an SSD1309 on 4-wire SPI: stacked on display_spi (D/C, optional RES).'
    license = 'gplv2+'
    inputs = ['display_spi']
    outputs = ['ssd1309_spi']
    tags = ['Display', 'IC']

    annotations = Decoder.annotations
    annotation_rows = Decoder.annotation_rows

    def __init__(self):
        self.reset()
