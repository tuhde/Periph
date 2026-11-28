from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.rtc.bq32000 import BQ32000Full as _BQ32000Full, I2C_ADDRESS as _BQ32000_ADDR

_periph_bq32000 = _BQ32000Full(_periph_i2c_conn(_BQ32000_ADDR, bus=${_bus}))
