from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.gas.sgp40 import SGP40Full as _SGP40Full

_periph_sgp40_bus = ${_bus}
_periph_sgp40 = _SGP40Full(_periph_i2c_conn(${_address}, bus=${_bus}))