"""
DS1307 64 x 8 serial I2C real-time clock (Maxim Integrated) sigrok protocol
decoder.

Transport input: stacks on the i2c decoder; a single-byte register pointer
follows the address byte on writes, and reads continue from the last pointer
(write-pointer / repeated START / read, or a separate read transaction). The
pointer auto-increments and wraps from 0x3F to 0x00.

Supported address: 0x68 (fixed; shared with the DS3231, BQ32000, PCF8523 and
others - stack only one of these decoders on a capture).

Annotates each byte against its register: the BCD time/date registers
0x00-0x06 on the data row (CH clock-halt flag, 12/24-hour mode with AM/PM),
CONTROL (OUT, SQWE, RS square-wave frequency) on the status row and the
56-byte battery-backed RAM (0x08-0x3F, with the RAM offset) on its own row.
A transaction that covers all seven time registers also gets a combined
YYYY-MM-DD hh:mm:ss annotation (24-hour) on the date/time row.

Warnings: illogical BCD values in the time registers, a time-register write
whose remaining registers follow the SECONDS write by more than one second
(the divider chain is reset on the SECONDS write), and an SCL clock above
100 kHz (estimated from the i2c decoder's bit timing; needs the samplerate).

No timing annotation pair is emitted: specs/rtc/ds1307_timing.conf defines no
conformance checks (see specs/rtc/ds1307.md, "Timing Constraints").
"""

from .pd import Decoder
