"""
file     ST7032
time     2026-12-15
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.connection.charlcd_i2c import I2CCharLcdConnection
from periph.chips.display.st7032 import ST7032Full


class ST7032:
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

    def __init__(self, bus: int = 0, lines: int = 2, columns: int = 16, supply: int = 0, contrast: int = -1):
        """
        label:
            en: '%1 init bus %2 lines (1/2) %3 columns (8/16) %4 supply (0=3.3 V, 1=5 V) %5 contrast (-1=preset) %6'
        params:
            bus:
                name: bus
                type: int
                default: '0'
                field: number
            lines:
                name: lines
                type: int
                default: '2'
                field: number
            columns:
                name: columns
                type: int
                default: '16'
                field: number
            supply:
                name: supply
                type: int
                default: '0'
                field: number
            contrast:
                name: contrast
                type: int
                default: '-1'
                field: number
        """
        connection = I2CConnection(0x3E, bus=bus)
        self._driver = ST7032Full(I2CCharLcdConnection(connection), lines, columns, supply, None if contrast < 0 else contrast)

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

    def set_contrast(self, value: int = 40):
        """
        label:
            en: '%1 set contrast (0..63) %2'
        params:
            value:
                name: value
                type: int
                default: '40'
                field: number
        """
        self._driver.set_contrast(value)

    def set_booster(self, enable: int = 1):
        """
        label:
            en: '%1 booster on (1) / off (0) %2'
        params:
            enable:
                name: enable
                type: int
                default: '1'
                field: number
        """
        self._driver.set_booster(bool(enable))

    def set_follower(self, enable: int = 1, ratio: int = 4):
        """
        label:
            en: '%1 follower on (1) / off (0) %2 ratio (0..7) %3'
        params:
            enable:
                name: enable
                type: int
                default: '1'
                field: number
            ratio:
                name: ratio
                type: int
                default: '4'
                field: number
        """
        self._driver.set_follower(bool(enable), ratio)

    def set_bias(self, quarter: int = 0):
        """
        label:
            en: '%1 bias 1/4 (1) / 1/5 (0) %2'
        params:
            quarter:
                name: quarter
                type: int
                default: '0'
                field: number
        """
        self._driver.set_bias(bool(quarter))

    def set_osc_frequency(self, value: int = 4):
        """
        label:
            en: '%1 oscillator frequency (0..7) %2'
        params:
            value:
                name: value
                type: int
                default: '4'
                field: number
        """
        self._driver.set_osc_frequency(value)

    def create_char(self, pattern: str, index: int = 0):
        """
        label:
            en: '%1 define character rows (comma separated) %2 as character %3'
        params:
            pattern:
                name: pattern
                type: str
            index:
                name: index
                type: int
                default: '0'
                field: number
        """
        self._driver.create_char(index, [int(v) for v in pattern.split(',')])

    def set_double_height(self, enable: int = 0):
        """
        label:
            en: '%1 double height on (1) / off (0) %2'
        params:
            enable:
                name: enable
                type: int
                default: '0'
                field: number
        """
        self._driver.set_double_height(bool(enable))

    def icon(self, enable: int = 0):
        """
        label:
            en: '%1 icon display on (1) / off (0) %2'
        params:
            enable:
                name: enable
                type: int
                default: '0'
                field: number
        """
        self._driver.icon(bool(enable))

    def write_icon(self, address: int = 0, value: int = 0):
        """
        label:
            en: '%1 write icon RAM address %2 value %3'
        params:
            address:
                name: address
                type: int
                default: '0'
                field: number
            value:
                name: value
                type: int
                default: '0'
                field: number
        """
        self._driver.write_icon(address, value)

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
