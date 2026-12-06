"""
PCF8577C 32/64-segment LCD direct/duplex driver (NXP) sigrok protocol decoder.

Stacks on the i2c decoder and matches the fixed I2C address 0x3A. The
PCF8577C is write-only: each I2C write is a control byte (MODE, BANK and the
segment byte vector V5:V0) followed by segment data bytes.

The decoder annotates:
  - the control byte (direct or duplex drive, displayed bank A/B, subaddress
    V5:V3, first segment byte register V2:V0)
  - the segment data bytes of a transaction (hex, the device and register each
    byte lands in after the SBV auto-increment of 2 in direct drive or 1 in
    duplex drive, and the lit segments S1-S32 with the bank or BP1/BP2 split)

Warnings: a read access (R/W = 1), a control-byte-only transfer (informational:
only MODE/BANK change, the segment data stay unchanged), a duplex-mode
subaddress above 3 (V5 undefined) and more segment bytes than a cascade of
eight devices accepts. No timing annotation pair is emitted: the datasheet
states no bus-decodable timing constraint.
"""

from .pd import Decoder
