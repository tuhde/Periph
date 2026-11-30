from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.light.veml6070 import VEML6070Full as _VEML6070Full

_periph_veml6070 = _VEML6070Full(_periph_i2c_conn(0x38, bus=${_bus}), _periph_i2c_conn(0x39, bus=${_bus}), _periph_i2c_conn(0x18, bus=${_bus}))
_periph_veml6070.init()
