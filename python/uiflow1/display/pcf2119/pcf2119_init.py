from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.display.pcf2119 import PCF2119Full as _PCF2119Full

_periph_pcf2119 = _PCF2119Full(_periph_i2c_conn(${_address}, bus=${_bus}), int(${_variant}), str(${_charset}), float(${_vlcd}) if float(${_vlcd}) > 0 else None)
