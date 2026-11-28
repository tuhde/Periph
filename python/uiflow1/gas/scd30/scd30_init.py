from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.gas.scd30 import SCD30Full as _SCD30Full

_periph_scd30 = _SCD30Full(_periph_i2c_conn(${_address}, bus=${_bus}))