from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.gyroscope.fxas21002c import FXAS21002CFull as _FXAS21002CFull

_periph_fxas21002c = _FXAS21002CFull(_periph_i2c_conn(int(${_address}), bus=${_bus}))