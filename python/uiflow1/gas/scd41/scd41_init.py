from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.gas.scd41 import SCD41Full as _SCD41Full

_periph_scd41 = _SCD41Full(_periph_i2c_conn(${_address}, bus=${_bus}))