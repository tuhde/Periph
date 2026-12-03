from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.display.pcf8566 import PCF8566Full as _PCF8566Full

_periph_pcf8566 = _PCF8566Full(_periph_i2c_conn(${_address}, bus=${_bus}))
