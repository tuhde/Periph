"""
file     PCD8544
time     2026-12-14
author
email
license  Apache License 2.0
"""

from machine import SPI, Pin
from periph.connection.display_micropython import DisplayConnection
from periph.connection.output_pin import MicroPythonOutputPin
from periph.chips.display.pcd8544 import PCD8544Full


class PCD8544:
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

    def __init__(self, bus: int = 2, sck: int = 18, mosi: int = 19, cs: int = 17, dc: int = 20, res: int = 21, contrast: int = 60, bias: int = 3, temp_coefficient: int = 0):
        """
        label:
            en: '%1 init SPI bus %2 SCK %3 MOSI %4 CE %5 D/C %6 RES %7 contrast (0..90) %8 bias (0..7) %9 temp. coefficient (0..3) %10'
        params:
            bus:
                name: bus
                type: int
                default: '2'
                field: number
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
            contrast:
                name: contrast
                type: int
                default: '60'
                field: number
            bias:
                name: bias
                type: int
                default: '3'
                field: number
            temp_coefficient:
                name: temp_coefficient
                type: int
                default: '0'
                field: number
        """
        spi = SPI(bus, baudrate=4000000, polarity=0, phase=0, sck=Pin(sck), mosi=Pin(mosi))
        connection = DisplayConnection(spi, MicroPythonOutputPin(cs), MicroPythonOutputPin(dc),
                                       MicroPythonOutputPin(res), None)
        self._driver = PCD8544Full(connection, contrast, bias, temp_coefficient)

    def clear(self):
        """
        label:
            en: '%1 clear framebuffer'
        """
        self._driver.clear()

    def set_pixel(self, x: int, y: int, enabled: int):
        """
        label:
            en: '%1 set pixel x %2 y %3 on (1/0) %4'
        params:
            x:
                name: x
                type: int
                field: number
            y:
                name: y
                type: int
                field: number
            enabled:
                name: enabled
                type: int
                field: number
        """
        self._driver.set_pixel(x, y, bool(enabled))

    def show(self):
        """
        label:
            en: '%1 show (send framebuffer)'
        """
        self._driver.show()

    def get_pixel(self, x: int, y: int) -> bool:
        """
        label:
            en: '%1 framebuffer pixel x %2 y %3'
        params:
            x:
                name: x
                type: int
                field: number
            y:
                name: y
                type: int
                field: number
        """
        return self._driver.get_pixel(x, y)

    def fill(self, enabled: int):
        """
        label:
            en: '%1 fill framebuffer on (1/0) %2'
        params:
            enabled:
                name: enabled
                type: int
                field: number
        """
        self._driver.fill(bool(enabled))

    def draw_line(self, x0: int, y0: int, x1: int, y1: int, enabled: int):
        """
        label:
            en: '%1 line x0 %2 y0 %3 x1 %4 y1 %5 on (1/0) %6'
        params:
            x0:
                name: x0
                type: int
                field: number
            y0:
                name: y0
                type: int
                field: number
            x1:
                name: x1
                type: int
                field: number
            y1:
                name: y1
                type: int
                field: number
            enabled:
                name: enabled
                type: int
                field: number
        """
        self._driver.draw_line(x0, y0, x1, y1, bool(enabled))

    def draw_rect(self, x: int, y: int, w: int, h: int, enabled: int, filled: int):
        """
        label:
            en: '%1 rectangle x %2 y %3 w %4 h %5 on (1/0) %6 filled (1/0) %7'
        params:
            x:
                name: x
                type: int
                field: number
            y:
                name: y
                type: int
                field: number
            w:
                name: w
                type: int
                field: number
            h:
                name: h
                type: int
                field: number
            enabled:
                name: enabled
                type: int
                field: number
            filled:
                name: filled
                type: int
                field: number
        """
        self._driver.draw_rect(x, y, w, h, bool(enabled), bool(filled))

    def blit(self, x: int, y: int, columns: list, height_pages: int):
        """
        label:
            en: '%1 bitmap x %2 y %3 column bytes (list) %4 height in pages %5'
        params:
            x:
                name: x
                type: int
                field: number
            y:
                name: y
                type: int
                field: number
            columns:
                name: columns
                type: list
                field: number
            height_pages:
                name: height_pages
                type: int
                field: number
        """
        self._driver.blit(x, y, bytes(columns), height_pages)

    def show_page(self, page: int):
        """
        label:
            en: '%1 show page (0..5) %2'
        params:
            page:
                name: page
                type: int
                field: number
        """
        self._driver.show_page(page)

    def set_contrast(self, value: int):
        """
        label:
            en: '%1 set contrast VOP (0..90) %2'
        params:
            value:
                name: value
                type: int
                field: number
        """
        self._driver.set_contrast(value)

    def set_bias(self, bias: int):
        """
        label:
            en: '%1 set bias (0..7) %2'
        params:
            bias:
                name: bias
                type: int
                field: number
        """
        self._driver.set_bias(bias)

    def set_temp_coefficient(self, tc: int):
        """
        label:
            en: '%1 set temperature coefficient (0..3) %2'
        params:
            tc:
                name: tc
                type: int
                field: number
        """
        self._driver.set_temp_coefficient(tc)

    def set_display(self, enabled: int):
        """
        label:
            en: '%1 display on (1/0) %2'
        params:
            enabled:
                name: enabled
                type: int
                field: number
        """
        self._driver.set_display(bool(enabled))

    def set_invert(self, enabled: int):
        """
        label:
            en: '%1 invert (1/0) %2'
        params:
            enabled:
                name: enabled
                type: int
                field: number
        """
        self._driver.set_invert(bool(enabled))

    def set_all_on(self, enabled: int):
        """
        label:
            en: '%1 all segments on (1/0) %2'
        params:
            enabled:
                name: enabled
                type: int
                field: number
        """
        self._driver.set_all_on(bool(enabled))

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

    def refresh(self):
        """
        label:
            en: '%1 refresh controller'
        """
        self._driver.refresh()

    def send_command(self, command: int):
        """
        label:
            en: '%1 send command byte %2'
        params:
            command:
                name: command
                type: int
                field: number
        """
        self._driver.send_command(command)
