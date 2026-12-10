"""
SSD1312 (128 x 64 OLED/PLED segment/common driver, SSD1306-compatible) sigrok protocol decoder.

Decodes the I2C traffic of a Solomon Systech SSD1312 (7-bit addresses 0x3C / 0x3D). It reuses the SSD1306 decoder core
and adds the SSD1312 differences: the 0x8D argument as pump mode (off / 7.5 / 8.0 / 9.0 / 10.0 V; the SSD1306 value 0x14 is
flagged invalid), the 0x20 addressing modes (page, COM-Page H-mode, SEG-Page H-mode), 0xAD (IREF), 0xD9 in units of 2 DCLK,
0xDA as SEG pin configuration, 0xDB limited to bits 5:4 and 0xFD (command lock). The scrolling, vertical scroll area, zoom
and GPIO commands are not in this revision's table and are flagged. Warnings: a command byte not in the table, a display
on without a valid charge pump enable and RAM data while scrolling is active.

Annotations: as the SSD1306 decoder (control bytes, commands, data runs, display status, warnings).
No timing annotation pair is emitted: the datasheet delays are recommended waits, not measured events.

Outputs OUTPUT_PYTHON packets:
  ('COMMAND', (byte, text)), ('DATA', (page, column, data_bytes))
"""

from .pd import Decoder
