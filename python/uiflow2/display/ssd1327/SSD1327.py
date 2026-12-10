"""
file     SSD1327
time     2026-12-10
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.chips.display.ssd1327 import SSD1327Full


class SSD1327:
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

    def __init__(self, bus: int = 0, address: int = 60):
        """
        label:
            en: '%1 init bus %2 address (0x3C=60, 0x3D=61) %3'
        params:
            bus:
                name: bus
                type: int
                default: '0'
                field: number
            address:
                name: address
                type: int
                default: '60'
                field: number
        """
        connection = I2CConnection(address, bus=bus)
        self._driver = SSD1327Full(connection)

    def clear(self, gray: int):
        """
        label:
            en: '%1 clear framebuffer gray (0..15) %2'
        params:
            gray:
                name: gray
                type: int
                field: number
        """
        self._driver.clear(gray)

    def set_pixel(self, x: int, y: int, gray: int):
        """
        label:
            en: '%1 set pixel x %2 y %3 gray (0..15) %4'
        params:
            x:
                name: x
                type: int
                field: number
            y:
                name: y
                type: int
                field: number
            gray:
                name: gray
                type: int
                field: number
        """
        self._driver.set_pixel(x, y, gray)

    def show(self):
        """
        label:
            en: '%1 show (send framebuffer)'
        """
        self._driver.show()

    def show_region(self, x: int, y: int, w: int, h: int):
        """
        label:
            en: '%1 show region x %2 y %3 w %4 h %5'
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
        """
        self._driver.show_region(x, y, w, h)

    def fill(self, gray: int):
        """
        label:
            en: '%1 fill framebuffer gray (0..15) %2'
        params:
            gray:
                name: gray
                type: int
                field: number
        """
        self._driver.fill(gray)

    def draw_line(self, x0: int, y0: int, x1: int, y1: int, gray: int):
        """
        label:
            en: '%1 line x0 %2 y0 %3 x1 %4 y1 %5 gray (0..15) %6'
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
            gray:
                name: gray
                type: int
                field: number
        """
        self._driver.draw_line(x0, y0, x1, y1, gray)

    def draw_rect(self, x: int, y: int, w: int, h: int, gray: int, filled: int):
        """
        label:
            en: '%1 rectangle x %2 y %3 w %4 h %5 gray (0..15) %6 filled (1/0) %7'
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
            gray:
                name: gray
                type: int
                field: number
            filled:
                name: filled
                type: int
                field: number
        """
        self._driver.draw_rect(x, y, w, h, gray, bool(filled))

    def set_contrast(self, value: int):
        """
        label:
            en: '%1 set contrast (0..255) %2'
        params:
            value:
                name: value
                type: int
                field: number
        """
        self._driver.set_contrast(value)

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

    def set_flip(self, horizontal: int, vertical: int):
        """
        label:
            en: '%1 flip horizontal (1/0) %2 vertical (1/0) %3'
        params:
            horizontal:
                name: horizontal
                type: int
                field: number
            vertical:
                name: vertical
                type: int
                field: number
        """
        self._driver.set_flip(bool(horizontal), bool(vertical))

    def set_start_line(self, line: int):
        """
        label:
            en: '%1 scroll: start line (0..127) %2'
        params:
            line:
                name: line
                type: int
                field: number
        """
        self._driver.set_start_line(line)

    def set_gray_linear(self):
        """
        label:
            en: '%1 linear gray table'
        """
        self._driver.set_gray_table(None)

    def scroll_start(self, right: int, interval: int):
        """
        label:
            en: '%1 scroll horizontally, right (1/0) %2 interval (0..7) %3'
        params:
            right:
                name: right
                type: int
                field: number
            interval:
                name: interval
                type: int
                field: number
        """
        self._driver.set_scroll_horizontal(bool(right), 0, 127, interval)
        self._driver.scroll_start()

    def scroll_stop(self):
        """
        label:
            en: '%1 stop scrolling'
        """
        self._driver.scroll_stop()
