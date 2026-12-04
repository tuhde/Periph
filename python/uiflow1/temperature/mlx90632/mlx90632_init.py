from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.temperature.mlx90632 import MLX90632Full as _MLX90632Full

_periph_mlx90632 = _MLX90632Full(_periph_i2c_conn(${_address}, bus=${_bus}, freq=400_000, reg_bytes=2))
