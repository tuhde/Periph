"""SSD1312 sigrok decoder: the SSD1306 decoder core with the SSD1312 command differences (see sigrok/ssd1306/pd.py)."""

import sigrokdecode as srd

from ssd1306.pd import (ANN_CMD, ANN_CTRL, ANN_DATA, ANN_READ, ANN_STATUS, ANN_WARNING, SIBLING_ONLY, _Core,
                        cmd_info)

PUMP = {0x10: 'disabled', 0x12: '7.5 V', 0x52: '8.0 V', 0x72: '9.0 V', 0x92: '10.0 V'}
ADDR_MODES = {0x02: 'page', 0x01: 'COM-Page H-mode', 0x09: 'SEG-Page H-mode'}

_CHANGED = {0xAD: (1, 'Internal IREF selection'), 0xFD: (1, 'Set command lock')}
# Not in this revision's command table: scrolling, vertical scroll area, zoom, GPIO.
_ABSENT = {0x26: 'scrolling', 0x27: 'scrolling', 0x29: 'scrolling', 0x2A: 'scrolling', 0x2C: 'content scroll',
           0x2D: 'content scroll', 0x2E: 'scrolling', 0x2F: 'scrolling', 0xA3: 'vertical scroll area',
           0xD6: 'zoom', 0xDC: 'GPIO'}


class _Chip(_Core):
    CHIP = 'SSD1312'
    PUMP_ON = (0x12, 0x52, 0x72, 0x92)
    SIBLINGS = {**SIBLING_ONLY, **{k: v + ' (not documented for the SSD1312)' for k, v in _ABSENT.items()}}

    def _cmd_info(self, code):
        if code in _ABSENT:
            return None
        if 0x18 <= code <= 0x1F:
            return None
        return _CHANGED.get(code) or cmd_info(code)

    def _decode_cmd(self, code, args):
        a = args
        if code == 0x20 and a:
            self.mode = a[0] & 3
            name = ADDR_MODES.get(a[0])
            return 'Set memory addressing mode: %s (0x%02X)' % (name or 'invalid', a[0])
        if code == 0x8D and a:
            self.pump = a[0] in self.PUMP_ON
            return 'Charge pump %s (0x%02X)%s' % (PUMP.get(a[0], 'invalid'), a[0],
                                                  ' (0x14 is the SSD1306 value)' if a[0] == 0x14 else '')
        if code == 0x81 and a and a[0] == 0:
            return 'Set contrast 0 (invalid: valid range 0x01..0xFF)'
        if code == 0xAD and a:
            return 'IREF %s (0x%02X)' % ('internal' if a[0] & 0x10 else 'external', a[0])
        if code == 0xD9 and a:
            return 'Set pre-charge phase 1 = %d, phase 2 = %d DCLK (units of 2 DCLK)' % (2 * (a[0] & 0x0F), 2 * (a[0] >> 4))
        if code == 0xDA and a:
            return 'SEG pins %s%s (0x%02X)' % ('odd/even' if a[0] & 0x10 else 'sequential',
                                               ', left/right swap' if a[0] & 0x20 else '', a[0])
        if code == 0xDB and a:
            return 'Set VCOMH deselect level 0x%02X%s' % (a[0], '' if not a[0] & ~0x30 else ' (bits outside 5:4 set)')
        if code == 0xFD:
            if a:
                return 'Command %s (0x%02X)' % ('lock' if a[0] & 4 else 'unlock', a[0])
            return 'Set command lock'
        return super()._decode_cmd(code, args)


class Decoder(_Chip, srd.Decoder):
    api_version = 3
    id = 'ssd1312'
    name = 'SSD1312'
    longname = 'Solomon Systech SSD1312 OLED controller-driver (I2C)'
    desc = 'Decode the control bytes, commands and display data of an SSD1312 on I2C, addresses 0x3C / 0x3D.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['ssd1312']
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
    id = 'ssd1312_spi'
    name = 'SSD1312 (SPI)'
    longname = 'Solomon Systech SSD1312 OLED controller-driver (4-wire SPI)'
    desc = 'Decode the control bytes, commands and display data of an SSD1312 on 4-wire SPI: stacked on display_spi (D/C, optional RES).'
    license = 'gplv2+'
    inputs = ['display_spi']
    outputs = ['ssd1312_spi']
    tags = ['Display', 'IC']

    annotations = Decoder.annotations
    annotation_rows = Decoder.annotation_rows

    def __init__(self):
        self.reset()
