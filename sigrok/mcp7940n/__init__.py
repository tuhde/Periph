"""
MCP7940N battery-backed I2C real-time clock/calendar sigrok protocol decoder.

Stacks on the i2c decoder. Matches the fixed address 0x6F (also used by the
MCP7941x family). Tracks the auto-incrementing register pointer across
multi-byte read and write transactions: the RTCC block 0x00-0x1F wraps
0x1F -> 0x00 and the SRAM block 0x20-0x5F wraps 0x5F -> 0x20. Every access is
annotated by register name.

Decodes the BCD time/date (0x00-0x06, 12- or 24-hour) into one date/time
value with ST, OSCRUN, PWRFAIL, VBATEN and LPYR, the CONTROL bits (OUT,
SQWEN, ALMxEN, EXTOSC, CRSTRIM, SQWFS), OSCTRIM as a ppm correction, both
alarms (match mode, ALMPOL, ALMxIF; flags read set also go to the Status
row), the power-down and power-up time-stamps and SRAM accesses. Register
accesses are also emitted on OUTPUT_PYTHON as
('REG_READ' | 'REG_WRITE', (reg, value)).

Warnings: an RTCWKDAY write with PWRFAIL clear after a read that showed it
set (the write clears PWRFAIL and the time-stamps), invalid BCD values,
reserved alarm mask codes, writes to the reserved registers 0x09, 0x10 and
0x17 and a register pointer beyond 0x5F.

The MCP7940N timing constraints have no bus-checked bound
(specs/rtc/mcp7940n_timing.conf defines no checks), so no conformance
annotation pair is emitted.
"""

from .pd import Decoder
