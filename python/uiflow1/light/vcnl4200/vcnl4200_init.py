from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.light.vcnl4200 import VCNL4200Full as _VCNL4200Full

_periph_vcnl4200 = _VCNL4200Full(_periph_i2c_conn(${_address}, bus=${_bus}))
