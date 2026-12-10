from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.display.ssd1315 import SSD1315Full as _SSD1315Full

_periph_ssd1315 = _SSD1315Full(_periph_i2c_conn(int(${_address}), bus=int(${_bus})),
                             external_vcc=bool(int(${_external_vcc})))
