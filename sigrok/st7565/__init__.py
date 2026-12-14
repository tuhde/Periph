"""
ST7565 / ST7567 (132 x 65 monochrome dot-matrix LCD controller-driver) sigrok protocol decoder, 4-wire SPI.

Stacks on the `display_spi` decoder (CS, A0 on its D/C# channel, optional RES): bytes with A0 low are command
bytes (arguments of double-byte commands included), bytes with A0 high are display RAM data. It can also be
stacked on the plain `spi` decoder; then A0 is unknown and every byte is listed raw. The controller cannot be
read over SPI. The companion decoder `st7567` decodes the ST7567 I2C interface with the same command table.

Commands are decoded by name with their arguments: column nibbles combined into a column number, page,
start line, regulation ratio, contrast, booster level, power control bits, bias, SEG / COM direction,
normal / inverse, all pixels on, display on / off, software reset, N-line inversion and the ST7567A
extension commands (high-power mode). Data is shown with the tracked page and column (the column
auto-increments up to 131; each byte is 8 vertical pixels, bit 0 on top) and a byte count.

Annotations:
  - Data:     one annotation per command, data-write run or raw byte
  - Status:   display on / off, power save, RES pulses
  - Warnings: unknown command byte, missing argument byte, data written past column 131

No timing annotation pair is emitted: the delays of the datasheet are recommended waits, not measured events.

Outputs OUTPUT_PYTHON packets:
  ('COMMAND', (byte, text)), ('DATA', (page, column, data_bytes)), ('BYTE', byte) on plain spi
"""

from .pd import Decoder
