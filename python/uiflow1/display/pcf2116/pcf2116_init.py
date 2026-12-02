from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.display.pcf2116 import PCF2116Full as _PCF2116Full

_periph_pcf2116 = _PCF2116Full(_periph_i2c_conn(${_address}, bus=${_bus}), int(${_layout}))
