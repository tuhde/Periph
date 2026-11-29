"""
VCNL4040 proximity sensor with ambient light sensor sigrok protocol decoder.

Stacks on the i2c decoder. Matches the fixed address 0x60. Every access is a
16-bit word addressed by an 8-bit command code, low byte first: a write is
`addr W, cmd, lo, hi`; a read is `addr W, cmd, Sr, addr R, lo, hi` (the
command code set by the write phase is kept for the following read).

Annotates on the data row, per word: ALS_CONF (integration time, persistence,
interrupt enable, shutdown), the ALS and PS thresholds, PS_CONF1/PS_CONF2
(duty, persistence, integration time, shutdown, 12/16-bit output, interrupt
mode), PS_CONF3/PS_MS (multi-pulse, smart persistence, active force, trigger,
sunlight cancellation, white channel, logic-output mode, IRED current), the
cancellation level, PS / ALS / white data (ALS with the lux for the ALS
integration time of the last ALS_CONF write seen, 80 ms before any write),
INT_FLAG (protection, ALS high/low, PS close/away) and ID.

Warnings: a write that sets reserved bits, a read of INT_FLAG that clears
pending flags, a PS threshold above 4095 written while PS_HD = 0 (12-bit
output; PS_HD is taken from the last PS_CONF2 write seen, reset value 0), a
write to a read-only command and a command code outside 0x00-0x0C.

The VCNL4040 timing constraints have no bus-checked bound
(specs/light/vcnl4040_timing.conf defines no checks), so no conformance
annotation pair is emitted.
"""

from .pd import Decoder
