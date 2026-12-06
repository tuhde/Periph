from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.temperature.stds75 import STDS75Full as _STDS75Full

_periph_stds75 = _STDS75Full(_periph_i2c_conn(${_address}, bus=${_bus}))
