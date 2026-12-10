"""
LSM6DSL 6-axis IMU (STMicroelectronics) sigrok protocol decoder.

Stacks on the i2c or the spi decoder. Matches I2C addresses 0x6A and 0x6B and
any SPI chip-select channel; for SPI the read bit (0x80) is stripped from the
first byte and the register is named from the remaining address.

Annotates every register of the register map by name; decodes CTRL1_XL /
CTRL2_G (ODR in Hz, full scale in g / dps), CTRL3_C, CTRL4_C, CTRL5_C,
CTRL6_C, CTRL7_G, CTRL8_XL, CTRL10_C, FIFO_CTRL1-FIFO_CTRL5, INT1_CTRL,
INT2_CTRL, MD1_CFG, MD2_CFG, TAP_CFG, TAP_THS_6D, INT_DUR2, WAKE_UP_THS,
WAKE_UP_DUR, FREE_FALL, STATUS_REG, FIFO_STATUS2, WAKE_UP_SRC, TAP_SRC,
D6D_SRC and FUNC_SRC1 into named flags; assembles burst reads of 0x20-0x2D as
temperature (degC), angular rate (rad/s) and acceleration (m/s^2) at the
last-seen full scales; assembles reads of 0x40-0x42 as the timestamp and
0x4B-0x4C as the step count; shows WHO_AM_I reads checked against 0x6A;
tracks FUNC_CFG_ACCESS and names bank-A register accesses
(CONFIG_PEDO_THS_MIN, SM_THS, PEDO_DEB_REG) while the bank is open; flags a
multi-byte read at IF_INC = 0 and any write of a non-zero FUNC_CFG_ACCESS
other than 0x80 / 0x00 as warnings.

For the Timing Constraint of specs/imu/lsm6dsl.md flagged for conformance it
emits the named start/end annotation pair the Sigrok Decoder section names:
reset_recovery_start / reset_recovery_done (CTRL3_C write setting SW_RESET to
the next transaction). The conformance checker reads these timestamps
directly from the decoded capture. A machine-readable copy of every
transaction is mirrored on OUTPUT_PYTHON as ('REG_READ' | 'REG_WRITE',
(register, bytes)).
"""

from .pd import Decoder
