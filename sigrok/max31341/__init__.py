"""
MAX31341 low-current I2C real-time clock sigrok protocol decoder.

Stacks on the i2c decoder. Matches the fixed address 0x69 (also used by the
ITG-3200 and some gyroscopes; RevID_reg 0x59 tells them apart). Tracks the
auto-incrementing register pointer (0x00-0x59, wraps 0x59 -> 0x00) across
multi-byte read and write transactions and annotates every access by
register name.

Decodes the BCD time/date (0x06-0x0C, century bit, 24-hour) into one
date/time value, the alarm registers with their mask bits and match rates,
Config_reg1 (ECLK, INTCN, CLKSEL, OSCONZ, RS, SWRSTN), Config_reg2
(DATA_RETEN, BREF, I2C timeout, Rd_RTC, Set_RTC), the interrupt polarity,
enable and status flags (status reads also go to the Status row), the
countdown timer registers, Pwr_mgmt_reg, Trickle_reg, Clock_sync_reg,
RevID_reg and the 64-byte RAM range. Register accesses are also emitted on
OUTPUT_PYTHON as ('REG_READ' | 'REG_WRITE', (reg, value)).

Warnings: a time write without a following Set_RTC 0 -> 1 pulse, Hours bit 6
set, TPAUSE with TE = 0, Timer_Init written while counting, reserved D_MODE
and SYNC_DELAY values, alarm mask combinations outside the rate table,
writes to read-only registers, a register pointer beyond 0x59 and an SCL
clock below 10 kHz (the bus timeout would reset the interface).

The MAX31341 timing constraints have no bus-checked bound
(specs/rtc/max31341_timing.conf defines no checks), so no conformance
annotation pair is emitted.
"""

from .pd import Decoder
