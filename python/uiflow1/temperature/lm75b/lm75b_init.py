from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.temperature.lm75b import LM75BFull as _LM75BFull

_periph_lm75b = _LM75BFull(_periph_i2c_conn(${_address}, bus=${_bus}))
