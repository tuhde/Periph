from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.gas.sps30 import SPS30Full as _SPS30Full

_periph_sps30 = _SPS30Full(_periph_i2c_conn(${_address}, bus=${_bus}))