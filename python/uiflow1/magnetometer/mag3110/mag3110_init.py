from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.magnetometer.mag3110 import MAG3110Full as _MAG3110Full

_periph_mag3110_bus = ${_bus}
_periph_mag3110 = _MAG3110Full(_periph_i2c_conn(${_address}, bus=${_bus}))