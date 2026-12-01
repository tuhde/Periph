"""
VEML6075 UVA and UVB light sensor sigrok protocol decoder.

Stacks on the i2c decoder. Matches the fixed address 0x10. Every access is a
16-bit word addressed by an 8-bit command code, low byte first: a write is
`addr W, cmd, lo, hi`; a read is `addr W, cmd, Sr, addr R, lo, hi` (the
command code set by the write phase is kept for the following read).

Annotates on the data row, per word: UV_CONF (integration time, HD, UV_TRIG,
UV_AF, SD), UVA / UVB / UVcomp1 / UVcomp2 data (the UVcomp2 read also shows
the compensated UV index from the last UVA, UVB and UVcomp1 reads seen, for
the integration time of the last UV_CONF write seen, 50 ms before any write,
using the default open-air coefficients of Vishay application note 84339)
and ID.

Warnings: a write that sets reserved bits (bit 7 or the high byte of
UV_CONF) or a reserved UV_IT code (101-111), a write to a read-only or
reserved command, a read whose command write ended with STOP instead of a
repeated start, a data read earlier than one integration time after a
UV_CONF write (needs the sample rate) and a command code outside 0x00-0x0C.

The VEML6075 timing constraints have no bus-checked bound
(specs/light/veml6075_timing.conf defines no checks), so no conformance
annotation pair is emitted.
"""

from .pd import Decoder
