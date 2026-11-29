from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.light.vcnl4040 import VCNL4040Full as _VCNL4040Full

_periph_vcnl4040 = _VCNL4040Full(_periph_i2c_conn(${_address}, bus=${_bus}))
