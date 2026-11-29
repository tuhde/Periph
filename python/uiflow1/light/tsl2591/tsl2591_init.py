from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.light.tsl2591 import TSL2591Full as _TSL2591Full

_periph_tsl2591 = _TSL2591Full(_periph_i2c_conn(${_address}, bus=${_bus}))
