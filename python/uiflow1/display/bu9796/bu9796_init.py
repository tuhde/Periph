from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.display.bu9796 import BU9796Full as _BU9796Full

_periph_bu9796 = _BU9796Full(_periph_i2c_conn(${_address}, bus=${_bus}))
