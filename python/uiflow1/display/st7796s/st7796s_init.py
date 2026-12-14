from machine import SPI as _SPI, Pin as _Pin
from periph.connection.display_micropython import DisplayConnection as _periph_display_conn
from periph.connection.output_pin import MicroPythonOutputPin as _periph_out_pin
from periph.chips.display.st7796s import ST7796SFull as _ST7796SFull

_periph_st7796s = _ST7796SFull(
    _periph_display_conn(_SPI(2, baudrate=15000000, polarity=0, phase=0,
                              sck=_Pin(${_sck}), mosi=_Pin(${_mosi})),
                         _periph_out_pin(${_cs}), _periph_out_pin(${_dc}),
                         _periph_out_pin(${_res}), None, bl=_periph_out_pin(${_bl})),
    int(${_rotation}), bool(${_mirror}), bool(${_invert}), bool(${_bgr}))
