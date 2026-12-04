"""
file     IST8310
time     2026-12-04
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.chips.magnetometer.ist8310 import IST8310Full


class IST8310:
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

    def __init__(self, bus: int = 0, address: int = 14):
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
                default: '14'
                field: number
        """
        connection = I2CConnection(address, bus=bus)
        self._driver = IST8310Full(connection)
        self._m = (0.0, 0.0, 0.0)

    def measure(self):
        """
        label:
            en: '%1 measure magnetic field'
        """
        self._m = self._driver.read_field()

    def field_x(self) -> float:
        """
        label:
            en: '%1 field X (uT)'
        """
        return self._m[0]

    def field_y(self) -> float:
        """
        label:
            en: '%1 field Y (uT)'
        """
        return self._m[1]

    def field_z(self) -> float:
        """
        label:
            en: '%1 field Z (uT)'
        """
        return self._m[2]

    def heading(self, declination_deg: float) -> float:
        """
        label:
            en: '%1 heading (deg), declination %2'
        params:
            declination_deg:
                name: declination_deg
                type: float
                default: '0'
                field: number
                max: '180'
                min: '-180'
        """
        return self._driver.heading(declination_deg)

    def data_ready(self) -> bool:
        """
        label:
            en: '%1 data ready'
        """
        return self._driver.data_ready()

    def data_overrun(self) -> bool:
        """
        label:
            en: '%1 data overrun'
        """
        return self._driver.data_overrun()

    def set_offset(self, x: float, y: float, z: float):
        """
        label:
            en: '%1 offset X %2 Y %3 Z %4 (uT)'
        params:
            x:
                name: x
                type: float
                default: '0'
                field: number
                max: '2500'
                min: '-2500'
            y:
                name: y
                type: float
                default: '0'
                field: number
                max: '2500'
                min: '-2500'
            z:
                name: z
                type: float
                default: '0'
                field: number
                max: '2500'
                min: '-2500'
        """
        self._driver.set_offset(x, y, z)

    def calibrate(self, seconds: float):
        """
        label:
            en: '%1 calibrate hard-iron offset for %2 s (rotate the board)'
        params:
            seconds:
                name: seconds
                type: float
                default: '10'
                field: number
                max: '120'
                min: '1'
        """
        self._driver.calibrate(seconds)

    def set_averaging(self, xz_samples: int, y_samples: int):
        """
        label:
            en: '%1 averaging X/Z %2 Y %3 samples (1, 2, 4, 8, 16)'
        params:
            xz_samples:
                name: xz_samples
                type: int
                default: '16'
                field: number
                max: '16'
                min: '1'
            y_samples:
                name: y_samples
                type: int
                default: '16'
                field: number
                max: '16'
                min: '1'
        """
        self._driver.set_averaging(xz_samples, y_samples)

    def soft_reset(self):
        """
        label:
            en: '%1 soft reset'
        """
        self._driver.soft_reset()

    def who_am_i(self) -> int:
        """
        label:
            en: '%1 device ID'
        """
        return self._driver.who_am_i()
