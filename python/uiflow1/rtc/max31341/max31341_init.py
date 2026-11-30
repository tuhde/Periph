from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.rtc.max31341 import MAX31341Full as _MAX31341Full, I2C_ADDRESS as _MAX31341_ADDR

_periph_max31341 = _MAX31341Full(_periph_i2c_conn(_MAX31341_ADDR, bus=${_bus}))
