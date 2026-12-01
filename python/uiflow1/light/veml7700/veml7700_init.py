from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.light.veml7700 import VEML7700Full as _VEML7700Full

_periph_veml7700 = _VEML7700Full(_periph_i2c_conn(${_address}, bus=${_bus}))
