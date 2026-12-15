from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.connection.charlcd_i2c import I2CCharLcdConnection as _periph_native_link
from periph.chips.display.st7032 import ST7032Full as _ST7032Full

_periph_st7032 = _ST7032Full(_periph_native_link(_periph_i2c_conn(0x3E, bus=${_bus})), int(${_lines}), int(${_columns}), int(${_supply}), None if int(${_contrast}) < 0 else int(${_contrast}))
