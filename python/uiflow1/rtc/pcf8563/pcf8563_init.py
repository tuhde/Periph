from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.rtc.pcf8563 import PCF8563Full as _PCF8563Full, I2C_ADDRESS as _PCF8563_ADDR

_periph_pcf8563 = _PCF8563Full(_periph_i2c_conn(_PCF8563_ADDR, bus=${_bus}))
