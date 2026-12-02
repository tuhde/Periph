"""
file     PCF2116
time     2026-12-02
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.chips.display.pcf2116 import PCF2116Full


class PCF2116:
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

    def __init__(self, bus: int = 0, address: int = 58, layout: int = 2):
        """
        label:
            en: '%1 init bus %2 address %3 layout (0=1x24, 1=2x12, 2=2x24, 3=4x12) %4'
        params:
            bus:
                name: bus
                type: int
                default: '0'
                field: number
            address:
                name: address
                type: int
                default: '58'
                field: number
            layout:
                name: layout
                type: int
                default: '2'
                field: number
                max: '3'
                min: '0'
        """
        connection = I2CConnection(address, bus=bus)
        self._driver = PCF2116Full(connection, layout)

    def clear(self):
        """
        label:
            en: '%1 clear display'
        """
        self._driver.clear()

    def home(self):
        """
        label:
            en: '%1 return home'
        """
        self._driver.home()

    def set_cursor(self, col: int = 0, row: int = 0):
        """
        label:
            en: '%1 set cursor col %2 row %3'
        params:
            col:
                name: col
                type: int
                default: '0'
                field: number
            row:
                name: row
                type: int
                default: '0'
                field: number
        """
        self._driver.set_cursor(col, row)

    def write(self, text: str):
        """
        label:
            en: '%1 write text %2'
        params:
            text:
                name: text
                type: str
        """
        self._driver.write(text)

    def print_at(self, text: str, col: int = 0, row: int = 0):
        """
        label:
            en: '%1 print text %2 at col %3 row %4'
        params:
            text:
                name: text
                type: str
            col:
                name: col
                type: int
                default: '0'
                field: number
            row:
                name: row
                type: int
                default: '0'
                field: number
        """
        self._driver.print_at(col, row, text)

    def display(self, enable: int = 1):
        """
        label:
            en: '%1 display on (1) / off (0) %2'
        params:
            enable:
                name: enable
                type: int
                default: '1'
                field: number
        """
        self._driver.display(bool(enable))

    def cursor(self, show: int = 0, blink: int = 0):
        """
        label:
            en: '%1 cursor on (1) / off (0) %2 blink (1/0) %3'
        params:
            show:
                name: show
                type: int
                default: '0'
                field: number
            blink:
                name: blink
                type: int
                default: '0'
                field: number
        """
        self._driver.cursor(bool(show), bool(blink))

    def shift_display(self, right: int = 1):
        """
        label:
            en: '%1 shift display right (1) / left (0) %2'
        params:
            right:
                name: right
                type: int
                default: '1'
                field: number
        """
        self._driver.shift_display(bool(right))
