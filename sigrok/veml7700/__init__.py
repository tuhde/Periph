"""
VEML7700 high-accuracy ambient light sensor sigrok protocol decoder.

Stacks on the i2c decoder. Matches the fixed address 0x10. Every access is a
16-bit word addressed by an 8-bit command code, low byte first: a write is
`addr W, cmd, lo, hi`; a read is `addr W, cmd, Sr, addr R, lo, hi` (the
command code set by the write phase is kept for the following read).

Annotates on the data row, per word: ALS_CONF_0 field by field (gain,
integration time, persistence, interrupt enable, shutdown), POWER_SAVING
(mode and enable), the ALS and WHITE counts (the ALS read also shows the lux
at the gain/integration time of the last ALS_CONF_0 write seen; the chip's
reset values, gain x1 and 100 ms, before any write), the ALS_WH / ALS_WL
thresholds, the ALS_INT flags (low/high threshold exceeded) and the ID
(verified against 0xC481).

Warnings: a write that sets reserved bits (ALS_CONF_0 bits 15:13, 10 and
3:2; POWER_SAVING bits 15:3), a write to a read-only command (0x04-0x07), a
read whose command write ended with STOP instead of a repeated start and a
command code above 0x07.

The VEML7700 timing constraints have no bus-checked bound
(specs/light/veml7700_timing.conf defines no checks), so no timing
annotation pair is emitted.
"""

from .pd import Decoder
