"""
TMP007 infrared temperature sensor sigrok protocol decoder.

Stacks on the i2c decoder. Recognizes any address in 0x40-0x47 (the eight
ADR1/ADR0 strap positions). Registers are 16-bit big-endian words behind a
1-byte pointer that persists between transactions.

Annotates every register access by name; the data row decodes TOBJ and TDIE
(14 bit in bits 15:2, 0.03125 deg C/LSB, flagging nDV), SENSOR_VOLTAGE
(156.25 nV/LSB) and DEVICE_ID (0x0078); the status row decodes CONFIG
(MOD, CR, ALRTEN, TC, INT/COMP), STATUS and STATUS_MASK flags and the four
limit registers in deg C. Warns on writes to read-only registers, a wrong
device ID, nDV and a MEMORY_ACCESS write that sets the store bit
("nonvolatile write").

No timing annotation pair is emitted: specs/temperature/tmp007_timing.conf
defines no conformance checks.
"""

from .pd import Decoder
