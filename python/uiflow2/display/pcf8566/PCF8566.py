"""
file     PCF8566
time     2026-12-03
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.chips.display.pcf8566 import PCF8566Full


class PCF8566:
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

    def __init__(self, bus: int = 0, address: int = 62):
        """
        label:
            en: '%1 init bus %2 address (62-63) %3'
        params:
            bus:
                name: bus
                type: int
                default: '0'
                field: number
            address:
                name: address
                type: int
                default: '62'
                field: number
                min: '62'
                max: '63'
        """
        connection = I2CConnection(address, bus=bus)
        self._driver = PCF8566Full(connection)

    def clear(self):
        """
        label:
            en: '%1 clear display'
        """
        self._driver.clear()

    def write_raw(self, address: int = 0, data: int = 0):
        """
        label:
            en: '%1 write byte at address %2 data %3'
        params:
            address:
                name: address
                type: int
                default: '0'
                field: number
                min: '0'
                max: '23'
            data:
                name: data
                type: int
                default: '0'
                field: number
                min: '0'
                max: '255'
        """
        self._driver.write_raw(address, bytes([data]))

    def set_digit_7seg(self, position: int = 0, segments: int = 0):
        """
        label:
            en: '%1 set digit position %2 segments %3'
        params:
            position:
                name: position
                type: int
                default: '0'
                field: number
                min: '0'
                max: '11'
            segments:
                name: segments
                type: int
                default: '0'
                field: number
                min: '0'
                max: '255'
        """
        self._driver.set_digit_7seg(position, segments)

    def enable(self):
        """
        label:
            en: '%1 enable display'
        """
        self._driver.enable()

    def disable(self):
        """
        label:
            en: '%1 disable display'
        """
        self._driver.disable()

    def set_mode(self, backplanes: int = 4, bias: int = 0):
        """
        label:
            en: '%1 set mode backplanes %2 bias (0=1/3, 1=1/2) %3'
        params:
            backplanes:
                name: backplanes
                type: int
                default: '4'
                field: number
                min: '1'
                max: '4'
            bias:
                name: bias
                type: int
                default: '0'
                field: number
                min: '0'
                max: '1'
        """
        self._driver.set_mode(backplanes, bias)

    def set_power_saving(self, on: int = 0):
        """
        label:
            en: '%1 power saving (0/1) %2'
        params:
            on:
                name: on
                type: int
                default: '0'
                field: number
                min: '0'
                max: '1'
        """
        self._driver.set_power_saving(bool(on))

    def set_blink(self, frequency: int = 0, alternate_bank: int = 0):
        """
        label:
            en: '%1 blink frequency (0-3) %2 alternate bank (0/1) %3'
        params:
            frequency:
                name: frequency
                type: int
                default: '0'
                field: number
                min: '0'
                max: '3'
            alternate_bank:
                name: alternate_bank
                type: int
                default: '0'
                field: number
                min: '0'
                max: '1'
        """
        self._driver.set_blink(frequency, bool(alternate_bank))

    def set_bank(self, input_bank: int = 0, output_bank: int = 0):
        """
        label:
            en: '%1 RAM bank input %2 output %3'
        params:
            input_bank:
                name: input_bank
                type: int
                default: '0'
                field: number
                min: '0'
                max: '1'
            output_bank:
                name: output_bank
                type: int
                default: '0'
                field: number
                min: '0'
                max: '1'
        """
        self._driver.set_bank(input_bank, output_bank)

    def device_select(self, subaddress: int = 0):
        """
        label:
            en: '%1 device select subaddress %2'
        params:
            subaddress:
                name: subaddress
                type: int
                default: '0'
                field: number
                min: '0'
                max: '7'
        """
        self._driver.device_select(subaddress)

    def columns_per_byte(self) -> int:
        """
        label:
            en: '%1 columns per byte'
        """
        return self._driver.columns_per_byte()
