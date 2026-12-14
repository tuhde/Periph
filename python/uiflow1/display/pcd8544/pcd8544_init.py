from periph.chips.display.pcd8544 import PCD8544Full as _PCD8544Full
from machine import SPI as _SPI, Pin as _Pin
from periph.connection.display_micropython import DisplayConnection as _periph_display_conn
from periph.connection.output_pin import MicroPythonOutputPin as _periph_out_pin

_periph_pcd8544 = _PCD8544Full(
    _periph_display_conn(_SPI(int(${_bus}), baudrate=4000000, polarity=0, phase=0,
                              sck=_Pin(int(${_sck})), mosi=_Pin(int(${_mosi}))),
                         _periph_out_pin(int(${_cs})), _periph_out_pin(int(${_dc})),
                         _periph_out_pin(int(${_res})), None),
    int(${_contrast}), int(${_bias}), int(${_temp_coefficient}))
