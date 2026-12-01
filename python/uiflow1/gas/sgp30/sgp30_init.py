from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.gas.sgp30 import SGP30Full as _SGP30Full

_periph_sgp30_bus = ${_bus}
_periph_sgp30 = _SGP30Full(_periph_i2c_conn(${_address}, bus=${_bus}))