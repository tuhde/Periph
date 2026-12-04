"""
MAG3110 3-axis magnetometer sigrok protocol decoder.

Stacks on the i2c decoder. Annotates register writes and pointer-set + read transactions by
register name and decodes DR_STATUS (ZYXOW … XDR), the X/Y/Z data bursts (big-endian, counts and
µT at 0.1 µT/LSB; 3-byte MSB-only bursts when CTRL_REG1.FR is set), WHO_AM_I (verified against
0xC4), SYSMOD (STANDBY / ACTIVE RAW / ACTIVE), the user offset registers (counts, value << 1),
DIE_TEMP (°C), CTRL_REG1 (ODR in Hz, OSR, FR, TM, AC) and CTRL_REG2 (AUTO_MRST_EN, RAW, Mag_RST).

Warnings: CTRL_REG1 writes that change more than AC while the chip is active, data bursts that
do not start at OUT_X_MSB (0x01), CTRL_REG2 writes without AUTO_MRST_EN, writes to read-only
registers and a WHO_AM_I other than 0xC4. No timing annotation pair is emitted:
specs/magnetometer/mag3110_timing.conf defines no checks.

Supported addresses: 0x0E (MAG3110), 0x0F (FXMS3110CD variant).
"""

from .pd import Decoder
