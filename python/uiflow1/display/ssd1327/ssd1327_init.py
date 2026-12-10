from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.display.ssd1327 import SSD1327Full as _SSD1327Full

_periph_ssd1327 = _SSD1327Full(_periph_i2c_conn(int(${_address}), bus=int(${_bus})))
