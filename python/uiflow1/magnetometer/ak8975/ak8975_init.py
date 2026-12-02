from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.magnetometer.ak8975 import AK8975Full as _AK8975Full

_periph_ak8975_bus = ${_bus}
_periph_ak8975 = _AK8975Full(_periph_i2c_conn(${_address}, bus=${_bus}))