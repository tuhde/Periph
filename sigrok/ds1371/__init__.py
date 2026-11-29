"""
DS1371 I2C 32-bit binary counter watchdog clock sigrok protocol decoder.

Stacks on the i2c decoder. Matches the fixed address 0x68 (shared with the
DS1307, DS3231 and PCF8523 — only one of them can be on a bus). Tracks the
auto-incrementing register pointer (0x00-0x08, wraps 0x08 -> 0x00) across
multi-byte read and write transactions and annotates every access by
register name.

Decodes the four time-of-day bytes (0x00-0x03) into the 32-bit counter and
its UTC date/time (Unix epoch, the driver convention), the three
watchdog/alarm bytes (0x04-0x06) into the 24-bit value with the tick
interpretation from the last CONTROL access seen (seconds in alarm mode,
1/4096 s in watchdog mode), CONTROL (EOSC, WACE, WD/ALM, INTCN, RS, AIE)
and STATUS (OSF, AF).

Warnings: a STATUS write with AF = 1 (ignored by the chip), a read of the
watchdog/alarm bytes while the counter runs in watchdog mode (the read
reloads the watchdog), a CONTROL write enabling AIE with WACE = 0 (no alarm
can fire), and a write to the reserved bits (CONTROL bit 4, STATUS bits 6:1).

The DS1371 timing constraints have no bus-checked bound
(specs/rtc/ds1371_timing.conf defines no checks), so no conformance
annotation pair is emitted.
"""

from .pd import Decoder
