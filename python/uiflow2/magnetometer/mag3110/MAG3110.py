"""
file     MAG3110
time     2026-12-04
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.chips.magnetometer.mag3110 import MAG3110Full


class MAG3110:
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
        self._driver = MAG3110Full(connection)
        self._m = (0.0, 0.0, 0.0)

    def measure(self):
        """
        label:
            en: '%1 read magnetic field'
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

    def heading(self) -> float:
        """
        label:
            en: '%1 heading (deg)'
        """
        return self._driver.heading()

    def read_temperature(self) -> float:
        """
        label:
            en: '%1 die temperature (C)'
        """
        return self._driver.read_temperature()

    def read_status(self) -> int:
        """
        label:
            en: '%1 DR_STATUS'
        """
        return self._driver.read_status()

    def data_ready(self) -> bool:
        """
        label:
            en: '%1 data ready'
        """
        return self._driver.poll_interrupt()

    def set_rate(self, odr_hz: float, oversampling: int):
        """
        label:
            en: '%1 data rate %2 Hz oversampling %3 (16, 32, 64, 128)'
        params:
            odr_hz:
                name: odr_hz
                type: float
                default: '80'
                field: number
                max: '80'
                min: '0.08'
            oversampling:
                name: oversampling
                type: int
                default: '16'
                field: number
                max: '128'
                min: '16'
        """
        self._driver.set_rate(odr_hz, oversampling)

    def rate(self) -> float:
        """
        label:
            en: '%1 data rate (Hz)'
        """
        return self._driver.get_rate()[0]

    def oversampling(self) -> int:
        """
        label:
            en: '%1 oversampling'
        """
        return self._driver.get_rate()[1]

    def standby(self):
        """
        label:
            en: '%1 standby'
        """
        self._driver.standby()

    def active(self):
        """
        label:
            en: '%1 active'
        """
        self._driver.active()

    def trigger(self):
        """
        label:
            en: '%1 triggered measurement'
        """
        self._m = self._driver.trigger()

    def set_fast_read(self, on: int):
        """
        label:
            en: '%1 fast read %2 (0 off, 1 on)'
        params:
            on:
                name: on
                type: int
                default: '0'
                field: number
                max: '1'
                min: '0'
        """
        self._driver.set_fast_read(bool(on))

    def set_raw_mode(self, raw: int):
        """
        label:
            en: '%1 raw mode %2 (0 off, 1 on)'
        params:
            raw:
                name: raw
                type: int
                default: '0'
                field: number
                max: '1'
                min: '0'
        """
        self._driver.set_raw_mode(bool(raw))

    def set_offsets(self, x: int, y: int, z: int):
        """
        label:
            en: '%1 offsets X %2 Y %3 Z %4 (counts)'
        params:
            x:
                name: x
                type: int
                default: '0'
                field: number
                max: '10000'
                min: '-10000'
            y:
                name: y
                type: int
                default: '0'
                field: number
                max: '10000'
                min: '-10000'
            z:
                name: z
                type: int
                default: '0'
                field: number
                max: '10000'
                min: '-10000'
        """
        self._driver.set_offsets(x, y, z)

    def calibrate_offsets(self, samples: int):
        """
        label:
            en: '%1 calibrate offsets with %2 samples (rotate the board)'
        params:
            samples:
                name: samples
                type: int
                default: '100'
                field: number
                max: '10000'
                min: '1'
        """
        self._driver.calibrate_offsets(samples)

    def sensor_reset(self):
        """
        label:
            en: '%1 magnetic sensor reset'
        """
        self._driver.sensor_reset()

    def who_am_i(self) -> int:
        """
        label:
            en: '%1 device ID'
        """
        return self._driver.who_am_i()
