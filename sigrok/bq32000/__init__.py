"""
BQ32000 real-time clock (Texas Instruments) sigrok protocol decoder.

Transport input: stacks on the i2c decoder; a single-byte register pointer
follows the address byte on writes, and reads continue from the last pointer
(write-pointer / repeated START / read, or a separate read transaction).

Supported address: 0x68 (fixed; shared with the DS3231, PCF8523 and
PCF85063A - stack only one of these decoders on a capture).

Tracks the auto-incrementing register pointer across multi-byte transactions
and annotates each byte against its register: the BCD time/date registers
0x00-0x06 with STOP, OF, CENT_EN and CENT on the data row; CAL_CFG1 (OUT, FT,
S, CAL with the ppm value), TCH2 and CFG2 (trickle-charger switch state), the
special-function key writes (SF KEY 1/2) and SFR (FTF, 512 Hz / 1 Hz
calibration output) on the status row. A transaction that covers all seven
time registers also gets a combined YYYY-MM-DD hh:mm:ss annotation on the
date/time row.

Warnings: SFR writes without the preceding key writes (0x5E to 0x20, then
0xC7 to 0x21), invalid BCD values in the time registers, and accesses to
reserved addresses (0x0A-0x1F, 0x23+).

No timing annotation pair is emitted: specs/rtc/bq32000_timing.conf defines
no conformance checks (see specs/rtc/bq32000.md, "Timing Constraints").
"""

from .pd import Decoder
