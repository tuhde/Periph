"""
file     HD44780
time     2026-12-14
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.connection.charlcd_pcf8574 import PCF8574CharLcdConnection
from periph.connection.charlcd_i2c import I2CCharLcdConnection
from periph.chips.display.hd44780 import HD44780Full


class HD44780:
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

    def __init__(self, bus: int = 0, address: int = 39, link: int = 0, columns: int = 16, rows: int = 2, rom: str = 'A00', tall_font: int = 0):
        """
        label:
            en: '%1 init bus %2 address %3 link (0=PCF8574 backpack, 1=native I2C) %4 columns %5 rows %6 ROM (A00/A02) %7 tall font (1/0) %8'
        params:
            bus:
                name: bus
                type: int
                default: '0'
                field: number
            address:
                name: address
                type: int
                default: '39'
                field: number
            link:
                name: link
                type: int
                default: '0'
                field: number
            columns:
                name: columns
                type: int
                default: '16'
                field: number
            rows:
                name: rows
                type: int
                default: '2'
                field: number
            rom:
                name: rom
                type: str
                default: 'A00'
            tall_font:
                name: tall_font
                type: int
                default: '0'
                field: number
        """
        connection = I2CConnection(address, bus=bus)
        if link:
            charlcd = I2CCharLcdConnection(connection)
        else:
            charlcd = PCF8574CharLcdConnection(connection)
        self._driver = HD44780Full(charlcd, columns, rows, rom, bool(tall_font))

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

    def write_char(self, code: int = 0):
        """
        label:
            en: '%1 write character code %2'
        params:
            code:
                name: code
                type: int
                default: '0'
                field: number
        """
        self._driver.write_char(code)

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

    def backlight(self, enable: int = 1):
        """
        label:
            en: '%1 backlight on (1) / off (0) %2'
        params:
            enable:
                name: enable
                type: int
                default: '1'
                field: number
        """
        self._driver.backlight(bool(enable))

    def set_entry_mode(self, increment: int = 1, shift: int = 0):
        """
        label:
            en: '%1 entry mode increment (1/0) %2 shift display (1/0) %3'
        params:
            increment:
                name: increment
                type: int
                default: '1'
                field: number
            shift:
                name: shift
                type: int
                default: '0'
                field: number
        """
        self._driver.set_entry_mode(bool(increment), bool(shift))

    def shift_cursor(self, right: int = 1):
        """
        label:
            en: '%1 shift cursor right (1) / left (0) %2'
        params:
            right:
                name: right
                type: int
                default: '1'
                field: number
        """
        self._driver.shift_cursor(bool(right))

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

    def set_ddram_address(self, address: int = 0):
        """
        label:
            en: '%1 set DDRAM address %2'
        params:
            address:
                name: address
                type: int
                default: '0'
                field: number
        """
        self._driver.set_ddram_address(address)

    def create_char(self, index: int = 0, pattern: str = '0,0,0,0,0,0,0,0'):
        """
        label:
            en: '%1 define character %2 rows %3'
        params:
            index:
                name: index
                type: int
                default: '0'
                field: number
            pattern:
                name: pattern
                type: str
                default: '0,0,0,0,0,0,0,0'
        """
        self._driver.create_char(index, [int(value) for value in pattern.split(',')])

    def send_command(self, byte: int = 0):
        """
        label:
            en: '%1 send command %2'
        params:
            byte:
                name: byte
                type: int
                default: '0'
                field: number
        """
        self._driver.send_command(byte)

    def send_data(self, byte: int = 0):
        """
        label:
            en: '%1 send data %2'
        params:
            byte:
                name: byte
                type: int
                default: '0'
                field: number
        """
        self._driver.send_data(byte)
