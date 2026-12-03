"""
PCF8566 24x4 universal LCD segment driver (NXP) sigrok protocol decoder.

Stacks on the i2c decoder and matches the I2C addresses 0x3E (SA0 = VSS)
and 0x3F (SA0 = VDD). The PCF8566 is write-only and uses a command-stream
protocol: each I2C write carries one or more command bytes (bit 7 = C, the
continuation flag) followed by display data bytes.

The decoder annotates:
  - Mode set (drive mode static / 1:2 / 1:3 / 1:4, 1/2 or 1/3 bias,
    display enable E, power-saving LP)
  - Load data pointer (RAM column 0-23)
  - Device select (subaddress 0-7)
  - Bank select (input / output bank)
  - Blink (frequency, alternate-bank mode)
  - the continuation bit of every command byte
  - display data bytes (hex; in the default 1:4 mode also the lit
    7-segment glyph per byte)

Warnings: a read access (R/W = 1), reserved opcodes, a data pointer above
23 and display data that overflows the 24-column RAM. The poweron_ready
conformance check is measured from capture start and needs no annotation.
"""

from .pd import Decoder
