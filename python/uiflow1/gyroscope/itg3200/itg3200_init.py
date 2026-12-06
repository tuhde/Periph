from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.gyroscope.itg3200 import ITG3200Full as _ITG3200Full

_periph_itg3200 = _ITG3200Full(_periph_i2c_conn(int(${_address}), bus=${_bus}))