from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.rtc.ds1371 import DS1371Full as _DS1371Full, I2C_ADDRESS as _DS1371_ADDR

_periph_ds1371 = _DS1371Full(_periph_i2c_conn(_DS1371_ADDR, bus=${_bus}))
