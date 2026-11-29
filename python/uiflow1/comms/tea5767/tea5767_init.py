from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.comms.tea5767 import TEA5767Full as _TEA5767Full

_periph_tea5767 = _TEA5767Full(_periph_i2c_conn(${_address}, bus=${_bus}),
                               frequency_mhz=${_frequency_mhz})
