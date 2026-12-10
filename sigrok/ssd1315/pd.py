"""SSD1315 sigrok decoder: the SSD1306 decoder core with the SSD1315 command differences (see sigrok/ssd1306/pd.py)."""

import sigrokdecode as srd

from ssd1306.pd import (ANN_CMD, ANN_CTRL, ANN_DATA, ANN_READ, ANN_STATUS, ANN_WARNING, SIBLING_ONLY, _Core,
                        cmd_info)

INTERVALS = {0: '6 frames', 1: '32 frames', 2: '64 frames', 3: '128 frames', 4: '3 frames', 5: '4 frames',
             6: '5 frames', 7: '2 frames'}
PUMP = {0x10: 'disabled', 0x14: '7.5 V', 0x94: '8.5 V', 0x95: '9.0 V'}
FRAME_S = 0.020          # two frame periods at the default frame rate (content-scroll spacing)

# Commands that differ from or extend the SSD1306 table (argument bytes, name).
_CHANGED = {
    0x26: (6, 'Right horizontal scroll setup'), 0x27: (6, 'Left horizontal scroll setup'),
    0x29: (7, 'Vertical and right horizontal scroll setup'), 0x2A: (7, 'Vertical and left horizontal scroll setup'),
    0x2C: (6, 'Right content scroll setup'), 0x2D: (6, 'Left content scroll setup'),
    0x23: (1, 'Set fade out / blinking'), 0xAD: (1, 'Internal IREF setting'), 0xD6: (1, 'Set zoom in'),
}


class _Chip(_Core):
    CHIP = 'SSD1315'
    PUMP_ON = (0x14, 0x94, 0x95)
    SCROLL_SETUPS = (0x26, 0x27, 0x29, 0x2A, 0x2C, 0x2D)
    INTERVALS = INTERVALS
    SIBLINGS = {k: v for k, v in SIBLING_ONLY.items() if k != 0xAD}

    def reset(self):
        super().reset()
        self.com_alternative = True
        self.last_content_ss = None
        self.samplerate = getattr(self, 'samplerate', None)

    def _cmd_info(self, code):
        return _CHANGED.get(code) or cmd_info(code)

    def _decode_cmd(self, code, args):
        a = args
        if code in (0x26, 0x27):
            d = 'right' if code == 0x26 else 'left'
            if len(a) == 6:
                return 'Horizontal scroll setup (%s): pages %d..%d, columns %d..%d, interval %s' % (
                    d, a[1] & 7, a[3] & 7, a[4] & 0x7F, a[5] & 0x7F, INTERVALS[a[2] & 7])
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
            if len(a) == 6:
                return 'Content scroll (%s) one column: pages %d..%d, columns %d..%d' % (
                    d, a[1] & 7, a[3] & 7, a[4] & 0x7F, a[5] & 0x7F)
            return 'Content scroll (%s)' % d
        if code == 0x23:
            if a:
                mode = {0: 'disabled', 2: 'fade out', 3: 'blinking'}.get((a[0] >> 4) & 3, 'invalid')
                return 'Fade / blink %s, %d frames per step' % (mode, 8 * ((a[0] & 0x0F) + 1))
            return 'Set fade out / blinking'
        if code == 0xAD:
            if a:
                return 'IREF %s%s (0x%02X)' % ('internal' if a[0] & 0x10 else 'external',
                                               ' 30 uA' if a[0] & 0x20 else ' 19 uA' if a[0] & 0x10 else '', a[0])
            return 'Internal IREF setting'
        if code == 0xD6:
            if a:
                return 'Zoom %s' % ('in' if a[0] & 1 else 'off')
            return 'Set zoom in'
        if code == 0x81 and a and a[0] == 0:
            return 'Set contrast 0 (invalid: valid range 0x01..0xFF)'
        if code == 0x8D and a:
            self.pump = a[0] in self.PUMP_ON
            return 'Charge pump %s (0x%02X)' % (PUMP.get(a[0], 'invalid'), a[0])
        if code == 0xD9 and a:
            return 'Set pre-charge phase 1 = %d, phase 2 = %d DCLK (units of 2 DCLK)' % (2 * (a[0] & 0x0F), 2 * (a[0] >> 4))
        if code == 0xDB and a:
            return 'Set VCOMH deselect level 0x%02X%s' % (a[0], '' if not a[0] & ~0x30 else ' (bits outside 5:4 set)')
        if code == 0xDA and a:
            self.com_alternative = bool(a[0] & 0x10)
        return super()._decode_cmd(code, args)

    def _command_byte(self, b, ss, es):
        if self.pend is None and b in (0x2C, 0x2D):
            if (self.samplerate and self.last_content_ss is not None
                    and (ss - self.last_content_ss) / self.samplerate < FRAME_S):
                self._warn(ss, es, 'Content scroll 0x%02X sent less than 2 frame periods after the previous one' % b)
            self.last_content_ss = ss
        super()._command_byte(b, ss, es)

    def _flush_cmd(self, ss, es, missing_ok=False):
        p = self.pend
        if p is not None and p[0] == 0xD6 and p[2] and p[2][0] & 1 and not self.com_alternative:
            self._warn(p[3], es, 'Zoom needs the alternative COM pin configuration (0xDA bit 4)')
        super()._flush_cmd(ss, es, missing_ok)

    def metadata(self, key, value):
        if key == srd.SRD_CONF_SAMPLERATE:
            self.samplerate = value


class Decoder(_Chip, srd.Decoder):
    api_version = 3
    id = 'ssd1315'
    name = 'SSD1315'
    longname = 'Solomon Systech SSD1315 OLED controller-driver (I2C)'
    desc = 'Decode the control bytes, commands and display data of an SSD1315 on I2C, addresses 0x3C / 0x3D.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['ssd1315']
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
    id = 'ssd1315_spi'
    name = 'SSD1315 (SPI)'
    longname = 'Solomon Systech SSD1315 OLED controller-driver (4-wire SPI)'
    desc = 'Decode the control bytes, commands and display data of an SSD1315 on 4-wire SPI: stacked on display_spi (D/C, optional RES).'
    license = 'gplv2+'
    inputs = ['display_spi']
    outputs = ['ssd1315_spi']
    tags = ['Display', 'IC']

    annotations = Decoder.annotations
    annotation_rows = Decoder.annotation_rows

    def __init__(self):
        self.reset()
