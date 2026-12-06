from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.temperature.tmp007 import TMP007Full as _TMP007Full

_periph_tmp007 = _TMP007Full(_periph_i2c_conn(int(${_address}), bus=${_bus}))