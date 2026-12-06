from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.memory._47xxx import EERAM47XXXFull as _EERAM47XXXFull

_periph_47xxx = _EERAM47XXXFull(_periph_i2c_conn(${_address}, bus=${_bus}, reg_bytes=2), ${_size}, _periph_i2c_conn(${_address} - 0x38, bus=${_bus}, reg_bytes=1))
