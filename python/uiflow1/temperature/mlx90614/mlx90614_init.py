from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.temperature.mlx90614 import MLX90614Full as _MLX90614Full

_periph_mlx90614 = _MLX90614Full(_periph_i2c_conn(${_address}, bus=${_bus}, freq=100_000), ${_address})
