"""
file     ST7565
time     2026-12-14
author
email
license  Apache License 2.0
"""

from machine import SPI, Pin
from periph.connection.display_micropython import DisplayConnection
from periph.connection.output_pin import MicroPythonOutputPin
from periph.connection.i2c_auto import I2CConnection
from periph.chips.display.st7565 import ST7565Full, ST7567Full, ST7567SpiFull


class ST7565:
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

    def __init__(self, chip: int = 7565, address: int = 0, bus: int = 2, sck: int = 18, mosi: int = 19, cs: int = 17, dc: int = 20, res: int = 21, column_offset: int = -1):
        """
        label:
            en: '%1 init chip %2 I2C address (0 = SPI) %3 SPI or I2C bus %4 SCK %5 MOSI %6 CS %7 D/C %8 RES %9 column offset %10'
        params:
            chip:
                name: chip
                type: int
                default: '7565'
                field: number
            address:
                name: address
                type: int
                default: '0'
                field: number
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
            column_offset:
                name: column_offset
                type: int
                default: '-1'
                field: number
        """
        options = {}
        if column_offset >= 0:
            options['column_offset'] = column_offset
        if address:
            self._driver = ST7567Full(I2CConnection(address, bus=bus), **options)
            return
        spi = SPI(bus, baudrate=4000000, polarity=0, phase=0, sck=Pin(sck), mosi=Pin(mosi))
        connection = DisplayConnection(spi, MicroPythonOutputPin(cs), MicroPythonOutputPin(dc),
                                       MicroPythonOutputPin(res), None)
        cls = ST7567SpiFull if chip == 7567 else ST7565Full
        self._driver = cls(connection, **options)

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
            en: '%1 show page (0..7) %2'
        params:
            page:
                name: page
                type: int
                field: number
        """
        self._driver.show_page(page)

    def write_icons(self, columns: list):
        """
        label:
            en: '%1 write icon line column bytes (list) %2'
        params:
            columns:
                name: columns
                type: list
                field: number
        """
        self._driver.write_icons(bytes(columns))

    def set_contrast(self, value: int):
        """
        label:
            en: '%1 set contrast (0..63) %2'
        params:
            value:
                name: value
                type: int
                field: number
        """
        self._driver.set_contrast(value)

    def set_regulation_ratio(self, ratio: float):
        """
        label:
            en: '%1 set regulation ratio (3.0..6.5) %2'
        params:
            ratio:
                name: ratio
                type: float
                field: number
        """
        self._driver.set_regulation_ratio(ratio)

    def set_bias(self, bias: int):
        """
        label:
            en: '%1 set bias (7/9) %2'
        params:
            bias:
                name: bias
                type: int
                field: number
        """
        self._driver.set_bias(bias)

    def set_booster(self, level: int):
        """
        label:
            en: '%1 set booster level (4/5/6) %2'
        params:
            level:
                name: level
                type: int
                field: number
        """
        self._driver.set_booster(level)

    def set_power(self, booster: int, regulator: int, follower: int):
        """
        label:
            en: '%1 power circuits booster (1/0) %2 regulator (1/0) %3 follower (1/0) %4'
        params:
            booster:
                name: booster
                type: int
                field: number
            regulator:
                name: regulator
                type: int
                field: number
            follower:
                name: follower
                type: int
                field: number
        """
        self._driver.set_power(bool(booster), bool(regulator), bool(follower))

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

    def set_all_on(self, enabled: int):
        """
        label:
            en: '%1 all pixels on (1/0) %2'
        params:
            enabled:
                name: enabled
                type: int
                field: number
        """
        self._driver.set_all_on(bool(enabled))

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
            en: '%1 scroll: start line (0..63) %2'
        params:
            line:
                name: line
                type: int
                field: number
        """
        self._driver.set_start_line(line)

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

    def set_n_line(self, lines: int):
        """
        label:
            en: '%1 N-line inversion, ST7567A only lines (0..32) %2'
        params:
            lines:
                name: lines
                type: int
                field: number
        """
        self._driver.set_n_line(lines)

    def set_high_power(self, enabled: int):
        """
        label:
            en: '%1 high power, ST7567A only (1/0) %2'
        params:
            enabled:
                name: enabled
                type: int
                field: number
        """
        self._driver.set_high_power(bool(enabled))
