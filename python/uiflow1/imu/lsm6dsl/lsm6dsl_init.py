from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.imu.lsm6dsl import LSM6DSLFull as _LSM6DSLFull

_periph_lsm6dsl = _LSM6DSLFull(_periph_i2c_conn(${_address}, bus=${_bus}))