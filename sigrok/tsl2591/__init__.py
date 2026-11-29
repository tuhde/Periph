"""
TSL2591 very-high-sensitivity light-to-digital converter sigrok protocol decoder.

Stacks on the i2c decoder. Matches the fixed address 0x29 and the read-only
alias 0x28. Every write starts with a command byte: CMD (bit 7) = 1 and
TRANSACTION (bits 6:5) = 01 select a register (bits 4:0, auto-increment); the
register pointer it sets is kept for the following (repeated-start or
stand-alone) read. TRANSACTION = 11 is a special function (0xE4 set
interrupt, 0xE6 clear ALS interrupt, 0xE7 clear both, 0xEA clear no-persist
interrupt).

Annotates on the data row: ENABLE (NPIEN, SAI, AIEN, AEN, PON), CONFIG (SRESET,
gain, integration time), the 16-bit persist and no-persist thresholds, PERSIST
(cycles), PID, ID, STATUS (NPINTR, AINT, AVALID) and the ADC data - CH0 and CH1
counts and, when both channels are read in one transaction, the lux from the
ams DN40 formula for the gain and integration time of the last CONFIG write
seen (medium gain / 100 ms before any CONFIG write).

Warnings: a data read before STATUS.AVALID was seen after enabling the ALS or
changing CONFIG, a saturated channel (36863 at 100 ms, 65535 otherwise), a
command byte with CMD = 0, a reserved TRANSACTION value and an undocumented
special function.

The TSL2591 timing constraints have no bus-checked bound
(specs/light/tsl2591_timing.conf defines no checks), so no conformance
annotation pair is emitted.
"""

from .pd import Decoder
