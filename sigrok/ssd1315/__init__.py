"""
SSD1315 (128 x 64 OLED/PLED segment/common driver, SSD1306-compatible) sigrok protocol decoder.

Decodes the I2C traffic of a Solomon Systech SSD1315 (7-bit addresses 0x3C / 0x3D). It reuses the SSD1306 decoder core
(command table, RAM tracker) and adds the SSD1315 differences: the 0x8D argument as pump mode (off / 7.5 / 8.5 / 9.0 V),
0xAD (IREF enable and value), 0xD9 in units of 2 DCLK, 0xDB limited to bits 5:4, the 7-byte 0x26 / 0x27 / 0x2C / 0x2D and
the 8-byte 0x29 / 0x2A setups with page, column and interval fields, 0x23 fade / blink, 0xD6 zoom and 0x81 0x00 flagged as
invalid. Warnings: a command byte not in the table (including the SSD1305 0xAD 0x8E), a scroll setup with a wrong
parameter count, a scroll setup while scrolling is active, 0x2C / 0x2D twice within 2 frame periods (needs the sample
rate), zoom without the alternative COM configuration and RAM data while scrolling is active.

Annotations: as the SSD1306 decoder (control bytes, commands, data runs, display status, warnings).
No timing annotation pair is emitted: the datasheet delays are recommended waits, not measured events.

Outputs OUTPUT_PYTHON packets:
  ('COMMAND', (byte, text)), ('DATA', (page, column, data_bytes))
"""

from .pd import Decoder
