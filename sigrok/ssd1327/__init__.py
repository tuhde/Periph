"""
SSD1327 (128 x 128, 16 gray levels OLED/PLED segment/common driver with controller) sigrok protocol decoder.

Decodes the I2C traffic of a Solomon Systech SSD1327 as used on the common 1.5" 128 x 128 grayscale OLED
modules. It stacks on the `i2c` decoder (7-bit addresses 0x3C / 0x3D, SA0 = VSS / VCI). A companion
decoder `ssd1327_spi` decodes the 4-wire SPI interface on top of `display_spi` with the same command table.

Every write is split into control bytes (Co, D/C) and payload. Command payloads are decoded into named
commands with their arguments (column / row window, contrast, re-map, start line, offset, display mode,
multiplex ratio, function selections, display on / off, phase length, clock, GPIO, second pre-charge, gray
scale table, pre-charge voltage, VCOMH, command lock, horizontal scroll setup / start / stop). Data
payloads are shown with the tracked row and column byte (two horizontally adjacent pixels per byte, low
nibble = left pixel; the pointer follows the column / row window and the re-map increment direction) and a
byte count. The chip cannot be read; a read transfer is flagged.

Annotations:
  - Data:     one annotation per control byte, command and data-write run
  - Status:   display state (on / off) taken from commands, RES low pulses on SPI
  - Warnings: command byte not in the SSD1327 table, missing arguments, commands sent while the interface
              is locked (0xFD 0x16) or while scrolling, a command stream with no command bytes, a read
              transfer; an address outside 0x3C / 0x3D is ignored

Outputs OUTPUT_PYTHON packets:
  ('COMMAND', (byte, text)), ('DATA', (row, column, data_bytes))
"""

from .pd import Decoder
