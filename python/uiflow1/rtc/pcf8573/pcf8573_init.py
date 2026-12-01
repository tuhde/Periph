from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.rtc.pcf8573 import PCF8573Full as _PCF8573Full

_periph_pcf8573 = _PCF8573Full(_periph_i2c_conn(${_address}, bus=${_bus}))
