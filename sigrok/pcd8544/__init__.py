"""
PCD8544 (48 x 84 monochrome LCD controller-driver, Nokia 3310 / 5110) sigrok protocol decoder, SPI.

Stacks on the `display_spi` decoder (CS = SCE, D/C on its D/C# channel, optional RES): bytes with D/C low are
command bytes, bytes with D/C high are display RAM data. It can also be stacked on the plain `spi` decoder;
then D/C is unknown and every byte is listed raw. The controller has no data output.

Commands are decoded by name with their arguments, tracking the H bit of Function set to pick the basic or
extended instruction set (H = 0 is assumed at capture start and after a RES pulse): function set, display
control, set Y / X address, temperature control, bias system and VOP (also shown as VLCD in volts). Data is
shown with the tracked bank and column (auto-incrementing, following the V bit) and a byte count.

Annotations:
  - Data:     one annotation per command, data-write run or raw byte
  - Status:   display mode, power-down, RES pulses
  - Warnings: reserved command code, X address above 83, Y address above 5

No timing annotation pair is emitted: the datasheet limits are setup / hold and clock-rate properties.

Outputs OUTPUT_PYTHON packets:
  ('COMMAND', (byte, text)), ('DATA', (bank, column, data_bytes)), ('BYTE', byte) on plain spi
"""

from .pd import Decoder
