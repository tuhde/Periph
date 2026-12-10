from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.display.ssd1312 import SSD1312Full as _SSD1312Full

_periph_ssd1312 = _SSD1312Full(_periph_i2c_conn(int(${_address}), bus=int(${_bus})),
                             external_vcc=bool(int(${_external_vcc})))
