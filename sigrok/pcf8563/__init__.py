"""
PCF8563 I2C real-time clock/calendar sigrok protocol decoder.

Stacks on the i2c decoder. Matches the fixed address 0x51 (shared with the
PCF85063A-class chips and some EEPROMs). Tracks the auto-incrementing
register pointer across multi-byte read and write transactions (0x00-0x0F,
wraps 0x0F -> 0x00) and annotates every access by register name.

Decodes the BCD time/date (0x02-0x08) into one YYYY-MM-DD hh:mm:ss value
with the weekday name, the VL (voltage-low) and C (century) bits,
Control_status_1 (STOP, TEST1, TESTC), Control_status_2 (TI_TP, AF, TF, AIE,
TIE; flags read set also go to the Status row), the four alarm registers
(field values and active-low AE_x enables), the CLKOUT frequency and the
timer settings (TE, source clock, countdown value). Register accesses are
also emitted on OUTPUT_PYTHON as ('REG_READ' | 'REG_WRITE', (reg, value)).

Warnings: a time-register write that does not cover 0x02-0x08 in one
transaction (the datasheet warns that split time accesses can corrupt the
time), invalid BCD values and non-zero N (must-be-zero) bits. Transfers
longer than one second cannot be detected without timestamps.

The PCF8563 timing constraints have no bus-checked bound
(specs/rtc/pcf8563_timing.conf defines no checks), so no conformance
annotation pair is emitted.
"""

from .pd import Decoder
