"""
ITG3200 three-axis gyroscope sigrok protocol decoder.

Stacks on the i2c decoder. Recognizes the addresses 0x68 (AD0 = 0) and 0x69
(AD0 = 1). Registers sit behind a 1-byte pointer that persists between
transactions; bursts auto-increment.

Annotates every register access by name; the status row decodes DLPF_FS,
INT_CFG, INT_STATUS and PWR_MGM into their fields and SMPLRT_DIV into the
sample rate (from the last DLPF_CFG seen); the data row decodes WHO_AM_I
(bits 6:1 = 110100) and burst reads of 0x1B-0x22 into temperature (deg C)
and the X/Y/Z rates (deg/s). Warns on writes to read-only data registers,
FS_SEL other than 3, a WHO_AM_I write (changes the I2C address) and
undocumented pointers.

No timing annotation pair is emitted: specs/gyroscope/itg3200_timing.conf
defines no conformance checks.
"""

from .pd import Decoder
