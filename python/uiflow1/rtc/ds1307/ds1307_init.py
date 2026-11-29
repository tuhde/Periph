from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.rtc.ds1307 import DS1307Full as _DS1307Full, I2C_ADDRESS as _DS1307_ADDR

_periph_ds1307 = _DS1307Full(_periph_i2c_conn(_DS1307_ADDR, bus=${_bus}))
