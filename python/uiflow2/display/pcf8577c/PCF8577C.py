"""
file     PCF8577C
time     2026-12-06
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.chips.display.pcf8577c import PCF8577CFull


class PCF8577C:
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

    def __init__(self, bus: int = 1):
        """
        label:
            en: '%1 init I2C bus %2 (address 0x3A)'
        params:
            bus:
                name: bus
                type: int
                default: '1'
                field: number
                min: '0'
                max: '7'
        """
        self._driver = PCF8577CFull(I2CConnection(0x3A, bus=bus))

    def clear(self):
        """
        label:
            en: '%1 clear display'
        """
        self._driver.clear()

    def set_segment(self, segment: int = 1, on: int = 1):
        """
        label:
            en: '%1 set segment %2 on %3'
        params:
            segment:
                name: segment
                type: int
                default: '1'
                field: number
                min: '1'
                max: '32'
            on:
                name: on
                type: int
                default: '1'
                field: number
                min: '0'
                max: '1'
        """
        self._driver.set_segment(segment, bool(on))

    def write_segments(self, bits: int = 0):
        """
        label:
            en: '%1 write segments mask %2'
        params:
            bits:
                name: bits
                type: int
                default: '0'
                field: number
                min: '0'
                max: '4294967295'
        """
        self._driver.write_segments(bits)

    def write_raw(self, byte0: int = 0, byte1: int = 0, byte2: int = 0, byte3: int = 0):
        """
        label:
            en: '%1 write raw bytes %2 %3 %4 %5'
        params:
            byte0:
                name: byte0
                type: int
                default: '0'
                field: number
                min: '0'
                max: '255'
            byte1:
                name: byte1
                type: int
                default: '0'
                field: number
                min: '0'
                max: '255'
            byte2:
                name: byte2
                type: int
                default: '0'
                field: number
                min: '0'
                max: '255'
            byte3:
                name: byte3
                type: int
                default: '0'
                field: number
                min: '0'
                max: '255'
        """
        self._driver.write_raw(bytes([byte0, byte1, byte2, byte3]))

    def set_mode(self, duplex: int = 0):
        """
        label:
            en: '%1 set mode duplex %2'
        params:
            duplex:
                name: duplex
                type: int
                default: '0'
                field: number
                min: '0'
                max: '1'
        """
        self._driver.set_mode(bool(duplex))

    def write_duplex(self, bp1: int = 0, bp2: int = 0):
        """
        label:
            en: '%1 write duplex BP1 %2 BP2 %3'
        params:
            bp1:
                name: bp1
                type: int
                default: '0'
                field: number
                min: '0'
                max: '4294967295'
            bp2:
                name: bp2
                type: int
                default: '0'
                field: number
                min: '0'
                max: '4294967295'
        """
        self._driver.write_duplex(bp1, bp2)

    def set_segment_duplex(self, segment: int = 1, backplane: int = 1, on: int = 1):
        """
        label:
            en: '%1 set duplex segment %2 backplane %3 on %4'
        params:
            segment:
                name: segment
                type: int
                default: '1'
                field: number
                min: '1'
                max: '32'
            backplane:
                name: backplane
                type: int
                default: '1'
                field: number
                min: '1'
                max: '2'
            on:
                name: on
                type: int
                default: '1'
                field: number
                min: '0'
                max: '1'
        """
        self._driver.set_segment_duplex(segment, backplane, bool(on))

    def write_bank(self, bank: int = 1, bits: int = 0):
        """
        label:
            en: '%1 write bank %2 mask %3'
        params:
            bank:
                name: bank
                type: int
                default: '1'
                field: number
                min: '0'
                max: '1'
            bits:
                name: bits
                type: int
                default: '0'
                field: number
                min: '0'
                max: '4294967295'
        """
        self._driver.write_bank(bank, bits)

    def show_bank(self, bank: int = 0):
        """
        label:
            en: '%1 show bank %2'
        params:
            bank:
                name: bank
                type: int
                default: '0'
                field: number
                min: '0'
                max: '1'
        """
        self._driver.show_bank(bank)

    def set_subaddress(self, subaddress: int = 0):
        """
        label:
            en: '%1 set subaddress %2'
        params:
            subaddress:
                name: subaddress
                type: int
                default: '0'
                field: number
                min: '0'
                max: '7'
        """
        self._driver.set_subaddress(subaddress)

    def write_raw_at(self, sbv: int = 0, data: int = 0):
        """
        label:
            en: '%1 write raw at sbv %2 data %3'
        params:
            sbv:
                name: sbv
                type: int
                default: '0'
                field: number
                min: '0'
                max: '63'
            data:
                name: data
                type: int
                default: '0'
                field: number
                min: '0'
                max: '255'
        """
        self._driver.write_raw_at(sbv, bytes([data]))

    def output_expander(self, bits: int = 0):
        """
        label:
            en: '%1 output expander mask %2'
        params:
            bits:
                name: bits
                type: int
                default: '0'
                field: number
                min: '0'
                max: '4294967295'
        """
        self._driver.output_expander(bits)
