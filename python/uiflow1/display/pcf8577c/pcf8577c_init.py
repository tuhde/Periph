from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.display.pcf8577c import PCF8577CFull as _PCF8577CFull

_periph_pcf8577c = _PCF8577CFull(_periph_i2c_conn(0x3A, bus=${_bus}))