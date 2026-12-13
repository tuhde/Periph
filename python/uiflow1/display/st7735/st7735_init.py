from machine import SPI as _SPI, Pin as _Pin
from periph.connection.display_micropython import DisplayConnection as _periph_display_conn
from periph.connection.output_pin import MicroPythonOutputPin as _periph_out_pin
from periph.chips.display.st7735 import ST7735Full as _ST7735Full

_periph_st7735 = _ST7735Full(
    _periph_display_conn(_SPI(2, baudrate=15000000, polarity=0, phase=0,
                              sck=_Pin(${_sck}), mosi=_Pin(${_mosi})),
                         _periph_out_pin(${_cs}), _periph_out_pin(${_dc}),
                         _periph_out_pin(${_res}), None, bl=_periph_out_pin(${_bl})),
    ('green_128x160', 'red_128x160', 'black_128x160', 'green_128x128',
     'mini_80x160', 'mini_80x160_ips')[int(${_panel})],
    int(${_rotation}))
