"""
PCF8573 I2C clock/calendar sigrok protocol decoder.

Stacks on the i2c decoder. Matches the addresses 0x68-0x6B (A1, A0; shared
with the DS3231, PCF8523, BQ32000, MPU-6050 and others, so only the PCF8573
should sit on the bus while decoding). Every write starts with the
mode-pointer byte 0 C2 C1 C0 0 B2 B1 B0; the decoder names the control nibble
(execute address, read flags, reset prescaler, time adjust, reset/set NODA,
reset COMP) and the address nibble (time/alarm hours, minutes, days,
months), and tracks it across transactions because reads return data for
the last mode pointer.

With execute address the data bytes are decoded as BCD hours, minutes, days
and months (address bits B1:B0 auto-increment without a carry into B2); a
transfer covering all four counters is also shown as one "MM-DD HH:MM"
value. With read flags each byte is decoded as NODA, COMP, POWF and the
SEC/MIN output levels (COMP and POWF also go to the Status row). Register
accesses are emitted on OUTPUT_PYTHON as ('REG_READ' | 'REG_WRITE',
(address, value)) for execute-address data, ('FLAGS', value) for flags reads
and ('CONTROL', mode_pointer) for every mode-pointer byte.

Warnings: bit 7 or bit 3 of the mode pointer set (the chip does not
acknowledge it), a data byte after a control that takes none, control 111
(not used), invalid BCD values and out-of-range time values.

The PCF8573 timing constraints have no bus-checked bound
(specs/rtc/pcf8573_timing.conf defines no checks), so no conformance
annotation pair is emitted.
"""

from .pd import Decoder
