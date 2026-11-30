"""
VEML6070 UVA light sensor sigrok protocol decoder.

Stacks on the i2c decoder and matches I2C addresses 0x38 (command write and LSB
read), 0x39 (MSB read) and the Alert Response Address 0x18. The chip has no
register pointer. Annotates, from specs/light/veml6070.md:

  - every command byte written to 0x38, decoded into ACK, ACK_THD (102 or 145
    steps), IT (1/2T, 1T, 2T, 4T) and SD (shutdown / running)
  - an MSB read from 0x39 combined with the following LSB read from 0x38 into
    the 16-bit UVA value in steps
  - Alert Response Address reads (the responding device, or no device alerting)

It warns on a write to 0x39 or 0x18, a command with invalid reserved bits
(bits 7:6 not 0 or bit 1 not 1), extra bytes after the command, a read longer
than one byte and a missing MSB/LSB pair. No conformance annotation pair is
emitted (no checked timing constraint).
"""

from .pd import Decoder
