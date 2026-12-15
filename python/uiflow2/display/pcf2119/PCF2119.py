"""
file     PCF2119
time     2026-12-15
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.chips.display.pcf2119 import PCF2119Full


class PCF2119:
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

    def __init__(self, charset: str, bus: int = 0, address: int = 58, variant: int = 2119, vlcd: float = 0):
        """
        label:
            en: '%1 init character set (A, D, E, F, I, R, S, W) %2 bus %3 address %4 chip (2119 / 2113) %5 internal VLCD in V (0 = generator off, external supply) %6'
        params:
            charset:
                name: charset
                type: str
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
            variant:
                name: variant
                type: int
                default: '2119'
                field: number
            vlcd:
                name: vlcd
                type: float
                default: '0'
                field: number
        """
        connection = I2CConnection(address, bus=bus)
        self._driver = PCF2119Full(connection, variant, charset if charset else 'A', vlcd if vlcd > 0 else None)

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

    def configure(self, layout: int = 0):
        """
        label:
            en: '%1 layout (0=2 lines, 1=1 line, 2=1 line MUX 1:9) %2'
        params:
            layout:
                name: layout
                type: int
                default: '0'
                field: number
                max: '2'
                min: '0'
        """
        self._driver.configure(layout)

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
            en: '%1 entry mode increment (1) / decrement (0) %2 shift (1/0) %3'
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

    def set_vlcd(self, volts: float = 0):
        """
        label:
            en: '%1 LCD voltage in V (0 = generator off) %2'
        params:
            volts:
                name: volts
                type: float
                default: '0'
                field: number
        """
        self._driver.set_vlcd(volts if volts > 0 else None)

    def set_icon_vlcd(self, volts: float = 0):
        """
        label:
            en: '%1 icon LCD voltage in V (0 = generator off) %2'
        params:
            volts:
                name: volts
                type: float
                default: '0'
                field: number
        """
        self._driver.set_icon_vlcd(volts if volts > 0 else None)

    def set_voltage_multiplier(self, stages: int = 4):
        """
        label:
            en: '%1 HV generator stages (2..4) %2'
        params:
            stages:
                name: stages
                type: int
                default: '4'
                field: number
                max: '4'
                min: '2'
        """
        self._driver.set_voltage_multiplier(stages)

    def set_temperature_coefficient(self, level: int = 0):
        """
        label:
            en: '%1 temperature coefficient level (0..3) %2'
        params:
            level:
                name: level
                type: int
                default: '0'
                field: number
                max: '3'
                min: '0'
        """
        self._driver.set_temperature_coefficient(level)

    def set_icon_mode(self, icons_only: int = 0, blink: int = 0, direct: int = 0):
        """
        label:
            en: '%1 icons only (1/0) %2 icon blink (1/0) %3 direct mode (1/0, never with external VLCD) %4'
        params:
            icons_only:
                name: icons_only
                type: int
                default: '0'
                field: number
            blink:
                name: blink
                type: int
                default: '0'
                field: number
            direct:
                name: direct
                type: int
                default: '0'
                field: number
        """
        self._driver.set_icon_mode(bool(icons_only), bool(blink), bool(direct))

    def set_icon(self, index: int = 0, enable: int = 1, blink: int = 0):
        """
        label:
            en: '%1 icon %2 on (1) / off (0) %3 blink (1/0) %4'
        params:
            index:
                name: index
                type: int
                default: '0'
                field: number
            enable:
                name: enable
                type: int
                default: '1'
                field: number
            blink:
                name: blink
                type: int
                default: '0'
                field: number
        """
        self._driver.set_icon(index, bool(enable), bool(blink))

    def clear_icons(self):
        """
        label:
            en: '%1 clear all icons'
        """
        self._driver.clear_icons()

    def set_orientation(self, mirror_columns: int = 0, mirror_rows: int = 0):
        """
        label:
            en: '%1 mirror columns (1/0) %2 mirror rows (1/0) %3'
        params:
            mirror_columns:
                name: mirror_columns
                type: int
                default: '0'
                field: number
            mirror_rows:
                name: mirror_rows
                type: int
                default: '0'
                field: number
        """
        self._driver.set_orientation(bool(mirror_columns), bool(mirror_rows))

    def set_screen(self, mirrored: int = 0):
        """
        label:
            en: '%1 split-screen mirrored (1/0) %2'
        params:
            mirrored:
                name: mirrored
                type: int
                default: '0'
                field: number
        """
        self._driver.set_screen(bool(mirrored))

    def create_char(self, pattern: str, index: int = 8):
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
                default: '8'
                field: number
        """
        self._driver.create_char(index, [int(v) for v in pattern.split(',')])

    def write_chars(self, codes: str):
        """
        label:
            en: '%1 write character codes (comma separated) %2'
        params:
            codes:
                name: codes
                type: str
        """
        self._driver.write_chars(bytes(int(v) for v in codes.split(',')))

    def reset_by_instruction(self):
        """
        label:
            en: '%1 re-initialise by instruction'
        """
        self._driver.reset_by_instruction()

    def read_busy(self) -> int:
        """
        label:
            en: '%1 busy flag (1 = busy)'
        """
        return int(self._driver.read_busy()[0])
