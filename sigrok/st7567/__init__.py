"""
ST7567 (132 x 65 monochrome dot-matrix LCD controller-driver) sigrok protocol decoder, I2C.

Decodes the I2C traffic of a Sitronix ST7567A / ST7567S. It stacks on the `i2c` decoder (7-bit addresses
0x3C to 0x3F). Every write is split into control bytes (Co, D/C) and payload; commands and display data are
decoded exactly like the SPI decoder `st7565` (shared command table, see sigrok/st7565/pd.py). Reads are
shown as status bytes.

Annotations:
  - Data:     one annotation per control byte, command, data-write run and read
  - Status:   display on / off, power save
  - Warnings: unknown command byte, missing argument byte, data written past column 131, reserved control bits

No timing annotation pair is emitted: the delays of the datasheet are recommended waits, not measured events.

Outputs OUTPUT_PYTHON packets:
  ('COMMAND', (byte, text)), ('DATA', (page, column, data_bytes)), ('STATUS', status_byte)
"""

from .pd import Decoder
