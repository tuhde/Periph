"""
SSD1309 (128 x 64 OLED/PLED segment/common driver, SSD1306-compatible, external VCC) sigrok protocol decoder.

Decodes the I2C traffic of a Solomon Systech SSD1309 (7-bit addresses 0x3C / 0x3D). It reuses the SSD1306 decoder core
and adds the SSD1309 differences: no charge pump (0x8D is flagged as not in the table and no "display on without charge
pump" warning is raised), the seven-parameter 0x26 / 0x27 / 0x29 / 0x2A / 0x2C / 0x2D scroll and content-scroll setups with
column windows and the SSD1309 interval table, 0xDB limited to bits 5:2, 0xDC (GPIO) and 0xFD (command lock).
Warnings: a command byte not in the table, a scroll setup while scrolling is active, 0x2C / 0x2D twice within 2 frame
periods (needs the sample rate) and RAM data while scrolling is active.

Annotations: as the SSD1306 decoder (control bytes, commands, data runs, display status, warnings).
No timing annotation pair is emitted: the datasheet delays are recommended waits, not measured events.

Outputs OUTPUT_PYTHON packets:
  ('COMMAND', (byte, text)), ('DATA', (page, column, data_bytes))
"""

from .pd import Decoder
