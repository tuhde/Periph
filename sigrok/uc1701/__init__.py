"""
UC1701x / NT7534 (132 x 65 monochrome dot-matrix LCD controller-driver) sigrok protocol decoder, 4-wire SPI.

Stacks on the `display_spi` decoder (CS, CD / A0 on its D/C# channel, optional RES): bytes with CD low are
command bytes (arguments of double-byte commands included), bytes with CD high are display RAM data. It can
also be stacked on the plain `spi` decoder; then CD is unknown and every byte is listed raw. The controllers
cannot be read over SPI.

The option `chip` selects `uc1701` (default) or `nt7534`. Both use the ST7565 command set, so the command
table is that of the `st7565` decoder (which must be installed beside this one), with these differences: the
regulation ratio is decoded with the selected chip's table, 0xFA (temperature compensation) exists only on the
UC1701, 0x85 / 0x84 (N-line inversion) only on the NT7534, and neither has the booster command 0xF8 or the
ST7567 extension command set.

Annotations:
  - Data:     one annotation per command, data-write run or raw byte
  - Status:   display on / off, power save, RES pulses
  - Warnings: unknown command byte, missing argument byte, data written past column 131

No timing annotation pair is emitted: the delays of the datasheet are recommended waits, not measured events.

Outputs OUTPUT_PYTHON packets:
  ('COMMAND', (byte, text)), ('DATA', (page, column, data_bytes)), ('BYTE', byte) on plain spi
"""

from .pd import Decoder
