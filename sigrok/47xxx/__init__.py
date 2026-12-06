"""
47L04/47C04/47L16/47C16 4/16 Kbit I2C EERAM sigrok protocol decoder.

Stacks on the i2c decoder. Matches the SRAM array addresses 0x50, 0x52, 0x54
and 0x56 (2-byte address, A2:A1 shown in the annotation) and the control
register addresses 0x18, 0x1A, 0x1C and 0x1E. Annotates SRAM byte/sequential
writes and random/sequential/current-address reads, STATUS reads and writes
decoded into AM / BP / ASE / EVENT, and COMMAND writes as Software Store
(0x33) or Software Recall (0xDD). Invalid COMMAND values, invalid control
register addresses and SRAM accesses that wrap past the last address are
flagged as warnings.
"""

from .pd import Decoder
