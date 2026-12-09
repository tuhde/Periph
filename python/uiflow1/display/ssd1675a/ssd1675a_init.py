from machine import SPI as _SPI, Pin as _Pin
from periph.connection.display_micropython import DisplayConnection as _periph_display_conn
from periph.connection.output_pin import MicroPythonOutputPin as _periph_out_pin
from periph.connection.input_pin import MicroPythonPin as _periph_in_pin
from periph.chips.display.ssd1675a import SSD1675AFull as _SSD1675AFull

_periph_ssd1675a = _SSD1675AFull(
    _periph_display_conn(_SPI(2, baudrate=4000000, polarity=0, phase=0,
                              sck=_Pin(${_sck}), mosi=_Pin(${_mosi})),
                         _periph_out_pin(${_cs}), _periph_out_pin(${_dc}),
                         _periph_out_pin(${_res}), _periph_in_pin(_Pin(${_busy}, _Pin.IN)),
                         reset_pulse_us=10000),
    height=int(${_height}))
