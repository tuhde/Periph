"""HD44780 character LCD protocol decoder (also SPLC780D, AiP31068, RW1063).

Stacks on the I2C decoder. Option `link`:

- `pcf8574` (default): the LCD sits behind a PCF8574 backpack with the usual wiring
  (P0 RS, P1 R/W, P2 E, P3 backlight, P4..P7 D4..D7), addresses 0x20-0x27 and
  0x38-0x3F (option `address` restricts to one). Nibbles are reassembled on the falling
  edge of E, following the 8-bit to 4-bit switch of the initialisation sequence.
- `native`: controllers with their own I2C interface (0x3C-0x3F), every value preceded
  by a control byte (0x00 instruction, 0x40 data).

Annotated: instructions by name and fields, data bytes and the text they form with the
DDRAM address, CGRAM rows as pixel patterns, backlight changes, the init_reset and
clear_execution timing pairs, and warnings (instruction before the previous one has
executed, R/W = 1, E left high at the end of a transaction). The 4-bit parallel link is
not decoded.
"""
from .pd import Decoder
