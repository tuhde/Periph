from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.connection.charlcd_pcf8574 import PCF8574CharLcdConnection as _periph_pcf_link
from periph.connection.charlcd_i2c import I2CCharLcdConnection as _periph_native_link
from periph.chips.display.hd44780 import HD44780Full as _HD44780Full

_periph_hd44780_link = _periph_native_link if int(${_link}) else _periph_pcf_link
_periph_hd44780 = _HD44780Full(_periph_hd44780_link(_periph_i2c_conn(${_address}, bus=${_bus})), int(${_columns}), int(${_rows}), str(${_rom}), bool(int(${_tall_font})))
