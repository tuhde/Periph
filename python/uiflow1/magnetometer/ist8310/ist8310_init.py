from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.magnetometer.ist8310 import IST8310Full as _IST8310Full

_periph_ist8310_bus = ${_bus}
_periph_ist8310 = _IST8310Full(_periph_i2c_conn(${_address}, bus=${_bus}))