from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.display.sh1107 import SH1107Full as _SH1107Full

_periph_sh1107 = _SH1107Full(_periph_i2c_conn(int(${_address}), bus=int(${_bus})))
