from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.display.ssd1309 import SSD1309Full as _SSD1309Full

_periph_ssd1309 = _SSD1309Full(_periph_i2c_conn(int(${_address}), bus=int(${_bus})))
