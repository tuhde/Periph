from machine import SPI as _SPI, Pin as _Pin
from periph.connection.display_micropython import DisplayConnection as _periph_display_conn
from periph.connection.output_pin import MicroPythonOutputPin as _periph_out_pin
from periph.chips.display.ili9341 import ILI9341Full as _ILI9341Full

_periph_ili9341 = _ILI9341Full(
    _periph_display_conn(_SPI(2, baudrate=10000000, polarity=0, phase=0,
                              sck=_Pin(${_sck}), mosi=_Pin(${_mosi})),
                         _periph_out_pin(${_cs}), _periph_out_pin(${_dc}),
                         _periph_out_pin(${_res}), None, bl=_periph_out_pin(${_bl})),
    int(${_rotation}), bool(${_mirror}), bool(${_invert}), bool(${_bgr}))
