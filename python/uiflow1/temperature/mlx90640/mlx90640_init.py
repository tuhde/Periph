from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.temperature.mlx90640 import MLX90640Full as _MLX90640Full

_periph_mlx90640 = _MLX90640Full(_periph_i2c_conn(${_address}, bus=${_bus}, freq=400_000, reg_bytes=2))
