"""
file     BU9796
time     2026-12-01
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.chips.display.bu9796 import BU9796Full


class BU9796:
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
            en: '%1 init bus %2 address %3'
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
        """
        connection = I2CConnection(address, bus=bus)
        self._driver = BU9796Full(connection)

    def clear(self):
        """
        label:
            en: '%1 clear'
        """
        self._driver.clear()

    def write_raw(self, address: int, value: int):
        """
        label:
            en: '%1 write address %2 byte %3'
        params:
            address:
                name: address
                type: int
                default: '0'
                field: number
                max: '14'
                min: '0'
            value:
                name: value
                type: int
                default: '0'
                field: number
                max: '255'
                min: '0'
        """
        self._driver.write_raw(address, bytes([value & 0xFF]))

    def set_segment(self, seg: int, com: int, on: int):
        """
        label:
            en: '%1 set segment %2 com %3 on %4'
        params:
            seg:
                name: seg
                type: int
                default: '0'
                field: number
                max: '14'
                min: '0'
            com:
                name: com
                type: int
                default: '0'
                field: number
                max: '7'
                min: '0'
            on:
                name: on
                type: int
                default: '1'
                field: number
                max: '1'
                min: '0'
        """
        self._driver.set_segment(seg, com, bool(on))

    def update(self):
        """
        label:
            en: '%1 update'
        """
        self._driver.update()

    def display_on(self):
        """
        label:
            en: '%1 display on'
        """
        self._driver.display_on()

    def display_off(self):
        """
        label:
            en: '%1 display off'
        """
        self._driver.display_off()

    def set_contrast(self, evr: int):
        """
        label:
            en: '%1 set contrast %2'
        params:
            evr:
                name: evr
                type: int
                default: '0'
                field: number
                max: '31'
                min: '0'
        """
        self._driver.set_contrast(evr)

    def set_duty(self, duty8: int):
        """
        label:
            en: '%1 1/8 duty (1) or 1/4 duty (0) %2'
        params:
            duty8:
                name: duty8
                type: int
                default: '1'
                field: number
                max: '1'
                min: '0'
        """
        self._driver.set_duty(bool(duty8))

    def set_frame_rate(self, hz: int):
        """
        label:
            en: '%1 frame rate %2 Hz'
        params:
            hz:
                name: hz
                type: int
                default: '80'
                field: number
                max: '233'
                min: '50'
        """
        self._driver.set_frame_rate(hz)

    def set_inversion(self, line: int):
        """
        label:
            en: '%1 line inversion %2'
        params:
            line:
                name: line
                type: int
                default: '0'
                field: number
                max: '1'
                min: '0'
        """
        self._driver.set_inversion(bool(line))

    def all_pixels(self, mode: int):
        """
        label:
            en: '%1 all pixels mode %2 (0 normal, 1 on, 2 off)'
        params:
            mode:
                name: mode
                type: int
                default: '0'
                field: number
                max: '2'
                min: '0'
        """
        self._driver.all_pixels(('normal', 'on', 'off')[mode])

    def software_reset(self):
        """
        label:
            en: '%1 software reset'
        """
        self._driver.software_reset()

    def read_register(self, which: int) -> int:
        """
        label:
            en: '%1 read register %2'
        params:
            which:
                name: which
                type: int
                default: '1'
                field: number
                max: '2'
                min: '1'
        """
        return self._driver.read_register(which)

    def get_pixel(self, seg: int, com: int) -> bool:
        """
        label:
            en: '%1 pixel seg %2 com %3'
        params:
            seg:
                name: seg
                type: int
                default: '0'
                field: number
                max: '14'
                min: '0'
            com:
                name: com
                type: int
                default: '0'
                field: number
                max: '7'
                min: '0'
        """
        return self._driver.get_pixel(seg, com)
