"""
IST8310 3-axis magnetometer sigrok protocol decoder.

Stacks on the i2c decoder. Annotates register names for each access and decodes
WAI (verified against 0x10), STAT1 (DRDY / DOR), CNTL1 (mode), CNTL2 (SRST / DREN / DRP)
and AVGCNTL (averaging per axis group) into fields. 6-byte data reads from 0x03 (X, Y, Z
little-endian) are shown in µT (3.3 LSB/µT) and as raw counts. No timing annotation pair
is emitted: specs/magnetometer/ist8310_timing.conf defines no checks.

Supported addresses: 0x0C–0x0F (CAD0/CAD1).
"""

from .pd import Decoder
