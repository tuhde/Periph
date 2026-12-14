from periph.chips.display.uc1701 import UC1701Full as _UC1701Full
from periph.chips.display.uc1701 import NT7534Full as _NT7534Full
from machine import SPI as _SPI, Pin as _Pin
from periph.connection.display_micropython import DisplayConnection as _periph_display_conn
from periph.connection.output_pin import MicroPythonOutputPin as _periph_out_pin

_periph_uc1701_args = {}
if int(${_width}) >= 0:
    _periph_uc1701_args['width'] = int(${_width})
if int(${_column_offset}) >= 0:
    _periph_uc1701_args['column_offset'] = int(${_column_offset})
_periph_uc1701 = (_NT7534Full if int(${_chip}) == 7534 else _UC1701Full)(
    _periph_display_conn(_SPI(int(${_bus}), baudrate=4000000, polarity=0, phase=0,
                              sck=_Pin(int(${_sck})), mosi=_Pin(int(${_mosi}))),
                         _periph_out_pin(int(${_cs})), _periph_out_pin(int(${_dc})),
                         _periph_out_pin(int(${_res})), None),
    **_periph_uc1701_args)
