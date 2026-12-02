"""
AK8975 3-axis magnetometer sigrok protocol decoder.

Stacks on the i2c decoder. Annotates register names for each access and decodes
WIA (verified against 0x48), ST1 (DRDY), ST2 (HOFL / DERR), CNTL modes, ASTC and the
ASAX/Y/Z sensitivity values. 6-byte data reads from 0x03 (7 with ST2) are shown as raw
counts and, once the ASA values were seen, as sensitivity-adjusted µT. Warns on prohibited
CNTL modes, writes to RSV/TS1/TS2 and I2CDIS writes, and emits the conformance pair
conversion_start (CNTL write of mode 0001) / conversion_done (first ST1 read with DRDY = 1).

Supported addresses: 0x0C–0x0F (CAD1/CAD0).
"""

from .pd import Decoder
