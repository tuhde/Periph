"""
SSD1327 4-wire SPI sigrok protocol decoder.

Stacks on the `display_spi` decoder (CS, D/C, optional RES) and decodes the SSD1327 command set and
display RAM data exactly like the I2C decoder `ssd1327` (shared command table, see sigrok/ssd1327/pd.py):
every byte sent with D/C low is a command byte (arguments included), every byte sent with D/C high is
display RAM data.
"""

from .pd import Decoder
