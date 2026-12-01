from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.light.veml6075 import VEML6075Full as _VEML6075Full

_periph_veml6075 = _VEML6075Full(_periph_i2c_conn(${_address}, bus=${_bus}))
