"""
TEA5767 single-chip FM stereo radio sigrok protocol decoder.

Stacks on the i2c decoder and matches the fixed address 0x60. The TEA5767
has no registers: every write sends five control bytes W1-W5 in fixed order
and every read returns five status bytes R1-R5, so the decoder tracks the
transaction direction and the byte position inside it.

Writes annotate MUTE, SM, the PLL word, SUD, SSL, HLSI, MS/MR/ML, SWP1/2,
STBY, BL, XTAL, SMUTE, HCC, SNC, SI, PLLREF and DTC, and once W5 completes
the tuned frequency in MHz derived from the PLL word with that same write's
HLSI and clock bits. A write stopped before W5 is annotated as partial with
a warning. Reads annotate RF, BLF and STEREO on the Status row, the PLL word
with its frequency (using the HLSI/clock of the last complete write), the
IF counter, the level ADC and the chip-identification bits, and warn if the
CI bits are not 0 or R5 is not 0x00.

Timing row: tune_settle_start at the STOP of every complete 5-byte write
and tune_settle_done at the START of the next read from 0x60 - the
tune_settle check of specs/comms/tea5767_timing.conf (min 10 ms).
"""

from .pd import Decoder
