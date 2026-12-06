"""
FXAS21002C 3-axis MEMS gyroscope (NXP) sigrok protocol decoder.

Stacks on the i2c decoder and decodes the single slave of the chip, which sits
at 0x20 (SA0 = GND) or 0x21 (SA0 = VDDIO). The decoder accepts I2C transport
only; the chip's SPI mode is not annotated. Every register of the register map
(STATUS/DR_STATUS 0x07 to CTRL_REG3 0x15) is annotated by name. DR_STATUS,
F_STATUS, F_SETUP, F_EVENT, INT_SRC_FLAG, WHO_AM_I, CTRL_REG0 to CTRL_REG3,
RT_CFG, RT_SRC, RT_THS, RT_COUNT and TEMP are decoded into named flags;
the output data rate, full scale, low-pass bandwidth and high-pass cutoff are
decoded into human-readable values. A burst read of 0x01-0x06 is assembled
into three signed 16-bit rates, converted to deg/s and rad/s at the last-seen
full scale. TEMP is decoded to degrees Celsius. WHO_AM_I reads are checked
against 0xD7. A CTRL_REG1 write with RST set is annotated as a software reset
(the chip does not acknowledge that write, which is expected).

The FXAS21002C datasheet gives no maximum for any timing, so the decoder
emits no conformance timing annotations.
"""

from .pd import Decoder
