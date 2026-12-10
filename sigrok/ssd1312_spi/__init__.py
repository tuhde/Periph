"""
SSD1312 4-wire SPI sigrok protocol decoder.

Stacks on the `display_spi` decoder (CS, D/C, optional RES) and decodes the SSD1312 command set and display data
exactly like the I2C decoder `ssd1312` (shared command table, see sigrok/ssd1312/pd.py): every byte sent with D/C low
is a command byte (arguments of multi-byte commands included), every byte sent with D/C high is display RAM
data. SPI cannot be read, so there are no read annotations.
"""

from .pd import Decoder
