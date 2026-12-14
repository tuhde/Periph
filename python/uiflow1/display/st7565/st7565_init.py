from periph.chips.display.st7565 import ST7565Full as _ST7565Full
from periph.chips.display.st7565 import ST7567Full as _ST7567Full
from periph.chips.display.st7565 import ST7567SpiFull as _ST7567SpiFull

_periph_st7565_args = {}
if int(${_column_offset}) >= 0:
    _periph_st7565_args['column_offset'] = int(${_column_offset})
if int(${_address}):
    from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
    _periph_st7565 = _ST7567Full(_periph_i2c_conn(int(${_address}), bus=int(${_bus})), **_periph_st7565_args)
else:
    from machine import SPI as _SPI, Pin as _Pin
    from periph.connection.display_micropython import DisplayConnection as _periph_display_conn
    from periph.connection.output_pin import MicroPythonOutputPin as _periph_out_pin
    _periph_st7565 = (_ST7567SpiFull if int(${_chip}) == 7567 else _ST7565Full)(
        _periph_display_conn(_SPI(int(${_bus}), baudrate=4000000, polarity=0, phase=0,
                                  sck=_Pin(int(${_sck})), mosi=_Pin(int(${_mosi}))),
                             _periph_out_pin(int(${_cs})), _periph_out_pin(int(${_dc})),
                             _periph_out_pin(int(${_res})), None),
        **_periph_st7565_args)
