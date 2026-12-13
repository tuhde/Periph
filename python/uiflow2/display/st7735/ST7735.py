"""
file     ST7735
time     2026-12-13
author
email
license  Apache License 2.0
"""

from machine import SPI, Pin
from periph.connection.display_micropython import DisplayConnection
from periph.connection.output_pin import MicroPythonOutputPin
from periph.chips.display.st7735 import ST7735Full


class ST7735:
    """
    note:
        en: ''
    details:
        color: '#C084FC'
        link: https://github.com/tuhde/Periph
        image: ''
        category: Custom
    example: ''
    """

    def __init__(self, sck: int = 18, mosi: int = 19, cs: int = 17, dc: int = 20, res: int = 21, bl: int = 22, panel: int = 0, rotation: int = 0):
        """
        label:
            en: '%1 init SCK %2 MOSI %3 CS %4 DC %5 RES %6 BL %7 panel (0 green, 1 red, 2 black, 3 1.44in, 4 mini, 5 mini IPS) %8 rotation (0-3) %9'
        params:
            sck:
                name: sck
                type: int
                default: '18'
                field: number
            mosi:
                name: mosi
                type: int
                default: '19'
                field: number
            cs:
                name: cs
                type: int
                default: '17'
                field: number
            dc:
                name: dc
                type: int
                default: '20'
                field: number
            res:
                name: res
                type: int
                default: '21'
                field: number
            bl:
                name: bl
                type: int
                default: '22'
                field: number
            panel:
                name: panel
                type: int
                default: '0'
                field: number
            rotation:
                name: rotation
                type: int
                default: '0'
                field: number
        """
        # Colours are 24-bit 0xRRGGBB values (the UIFlow colour picker) converted to RGB565.
        spi = SPI(2, baudrate=15000000, polarity=0, phase=0, sck=Pin(sck), mosi=Pin(mosi))
        connection = DisplayConnection(spi, MicroPythonOutputPin(cs), MicroPythonOutputPin(dc),
                                       MicroPythonOutputPin(res), None, bl=MicroPythonOutputPin(bl))
        panels = ('green_128x160', 'red_128x160', 'black_128x160', 'green_128x128',
                  'mini_80x160', 'mini_80x160_ips')
        self._driver = ST7735Full(connection, panels[panel], rotation)

    def fill(self, color: int):
        """
        label:
            en: '%1 fill screen color (0xRRGGBB) %2'
        params:
            color:
                name: color
                type: int
                default: '0'
                field: number
        """
        self._driver.fill(ST7735Full.color565(color >> 16, (color >> 8) & 0xFF, color & 0xFF))

    def fill_rect(self, x: int, y: int, w: int, h: int, color: int):
        """
        label:
            en: '%1 fill rectangle x %2 y %3 width %4 height %5 color (0xRRGGBB) %6'
        params:
            x:
                name: x
                type: int
                default: '0'
                field: number
            y:
                name: y
                type: int
                default: '0'
                field: number
            w:
                name: w
                type: int
                default: '20'
                field: number
            h:
                name: h
                type: int
                default: '10'
                field: number
            color:
                name: color
                type: int
                default: '16777215'
                field: number
        """
        self._driver.fill_rect(x, y, w, h, ST7735Full.color565(color >> 16, (color >> 8) & 0xFF, color & 0xFF))

    def draw_pixel(self, x: int, y: int, color: int):
        """
        label:
            en: '%1 draw pixel x %2 y %3 color (0xRRGGBB) %4'
        params:
            x:
                name: x
                type: int
                default: '0'
                field: number
            y:
                name: y
                type: int
                default: '0'
                field: number
            color:
                name: color
                type: int
                default: '16777215'
                field: number
        """
        self._driver.draw_pixel(x, y, ST7735Full.color565(color >> 16, (color >> 8) & 0xFF, color & 0xFF))

    def draw_line(self, x0: int, y0: int, x1: int, y1: int, color: int):
        """
        label:
            en: '%1 draw line x0 %2 y0 %3 x1 %4 y1 %5 color (0xRRGGBB) %6'
        params:
            x0:
                name: x0
                type: int
                default: '0'
                field: number
            y0:
                name: y0
                type: int
                default: '0'
                field: number
            x1:
                name: x1
                type: int
                default: '127'
                field: number
            y1:
                name: y1
                type: int
                default: '159'
                field: number
            color:
                name: color
                type: int
                default: '16777215'
                field: number
        """
        self._driver.draw_line(x0, y0, x1, y1, ST7735Full.color565(color >> 16, (color >> 8) & 0xFF, color & 0xFF))

    def draw_rect(self, x: int, y: int, w: int, h: int, color: int, fill: int):
        """
        label:
            en: '%1 draw rectangle x %2 y %3 width %4 height %5 color (0xRRGGBB) %6 fill (0/1) %7'
        params:
            x:
                name: x
                type: int
                default: '0'
                field: number
            y:
                name: y
                type: int
                default: '0'
                field: number
            w:
                name: w
                type: int
                default: '20'
                field: number
            h:
                name: h
                type: int
                default: '10'
                field: number
            color:
                name: color
                type: int
                default: '16777215'
                field: number
            fill:
                name: fill
                type: int
                default: '0'
                field: number
        """
        self._driver.draw_rect(x, y, w, h, ST7735Full.color565(color >> 16, (color >> 8) & 0xFF, color & 0xFF), bool(fill))

    def set_rotation(self, rotation: int):
        """
        label:
            en: '%1 rotation (0-3) %2'
        params:
            rotation:
                name: rotation
                type: int
                default: '0'
                field: number
        """
        self._driver.set_rotation(rotation)

    def set_inversion(self, on: int):
        """
        label:
            en: '%1 inversion (0/1) %2'
        params:
            on:
                name: on
                type: int
                default: '1'
                field: number
        """
        self._driver.set_inversion(bool(on))

    def display(self, state: int):
        """
        label:
            en: '%1 display on (1) / off (0) %2'
        params:
            state:
                name: state
                type: int
                default: '1'
                field: number
        """
        self._driver.display_on() if state else self._driver.display_off()

    def set_backlight(self, on: int):
        """
        label:
            en: '%1 backlight on (1) / off (0) %2'
        params:
            on:
                name: on
                type: int
                default: '1'
                field: number
        """
        self._driver.set_backlight(bool(on))

    def set_scroll_area(self, top: int, bottom: int):
        """
        label:
            en: '%1 scroll area fixed top %2 bottom %3'
        params:
            top:
                name: top
                type: int
                default: '0'
                field: number
            bottom:
                name: bottom
                type: int
                default: '0'
                field: number
        """
        self._driver.set_scroll_area(top, bottom)

    def scroll(self, offset: int):
        """
        label:
            en: '%1 scroll to offset %2'
        params:
            offset:
                name: offset
                type: int
                default: '0'
                field: number
        """
        self._driver.scroll(offset)

    def scroll_off(self):
        """
        label:
            en: '%1 scroll off'
        """
        self._driver.scroll_off()

    def set_vcom(self, code: int):
        """
        label:
            en: '%1 VCOM code (0-63) %2'
        params:
            code:
                name: code
                type: int
                default: '14'
                field: number
        """
        self._driver.set_vcom(code)

    def sleep(self):
        """
        label:
            en: '%1 sleep'
        """
        self._driver.sleep()

    def wake(self):
        """
        label:
            en: '%1 wake'
        """
        self._driver.wake()
