"""
file     Scd30
time     2026-11-28
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.chips.gas.scd30 import SCD30Full


class Scd30:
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

    def __init__(self, bus: int = 0, address: int = 97):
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
                default: '97'
                field: number
        """
        connection = I2CConnection(address, bus=bus)
        self._driver = SCD30Full(connection)
        self._m = {}

    def read(self):
        """
        label:
            en: '%1 wait for new sample'
        """
        self._m = self._driver.read()

    def co2(self) -> float:
        """
        label:
            en: '%1 CO2 (ppm)'
        """
        return self._m.get('co2_ppm', 0)

    def temperature(self) -> float:
        """
        label:
            en: '%1 temperature (C)'
        """
        return self._m.get('temperature_c', 0)

    def humidity(self) -> float:
        """
        label:
            en: '%1 humidity (%RH)'
        """
        return self._m.get('humidity_rh', 0)

    def read_co2(self) -> float:
        """
        label:
            en: '%1 fresh CO2 (ppm)'
        """
        return self._driver.read_co2()

    def read_temperature(self) -> float:
        """
        label:
            en: '%1 fresh temperature (C)'
        """
        return self._driver.read_temperature()

    def read_humidity(self) -> float:
        """
        label:
            en: '%1 fresh humidity (%RH)'
        """
        return self._driver.read_humidity()

    def data_ready(self) -> bool:
        """
        label:
            en: '%1 data ready'
        """
        return self._driver.data_ready()

    def read_measurement(self):
        """
        label:
            en: '%1 read current sample'
        """
        co2, t, rh = self._driver.read_measurement()
        self._m = {'co2_ppm': co2, 'temperature_c': t, 'humidity_rh': rh}

    def start(self, pressure_pa: int):
        """
        label:
            en: '%1 start, pressure (Pa, 0 = off) %2'
        params:
            pressure_pa:
                name: pressure_pa
                type: int
                default: '0'
                field: number
                max: '140000'
                min: '0'
        """
        self._driver.start(pressure_pa)

    def stop(self):
        """
        label:
            en: '%1 stop'
        """
        self._driver.stop()

    def set_interval(self, seconds: int):
        """
        label:
            en: '%1 interval (2-1800 s) %2'
        params:
            seconds:
                name: seconds
                type: int
                default: '2'
                field: number
                max: '1800'
                min: '2'
        """
        self._driver.set_interval(seconds)

    def get_interval(self) -> int:
        """
        label:
            en: '%1 interval (s)'
        """
        return self._driver.get_interval()

    def set_auto_calibration(self, enabled: int):
        """
        label:
            en: '%1 auto calibration (0/1) %2'
        params:
            enabled:
                name: enabled
                type: int
                default: '0'
                field: number
                max: '1'
                min: '0'
        """
        self._driver.set_auto_calibration(bool(enabled))

    def get_auto_calibration(self) -> bool:
        """
        label:
            en: '%1 auto calibration on'
        """
        return self._driver.get_auto_calibration()

    def set_forced_calibration(self, ppm: int):
        """
        label:
            en: '%1 forced recalibration (400-2000 ppm) %2'
        params:
            ppm:
                name: ppm
                type: int
                default: '400'
                field: number
                max: '2000'
                min: '400'
        """
        self._driver.set_forced_calibration(ppm)

    def get_forced_calibration(self) -> int:
        """
        label:
            en: '%1 forced recalibration value (ppm)'
        """
        return self._driver.get_forced_calibration()

    def set_temperature_offset(self, kelvin: float):
        """
        label:
            en: '%1 temperature offset (K) %2'
        params:
            kelvin:
                name: kelvin
                type: float
                default: '0.0'
                field: number
        """
        self._driver.set_temperature_offset(kelvin)

    def get_temperature_offset(self) -> float:
        """
        label:
            en: '%1 temperature offset (K)'
        """
        return self._driver.get_temperature_offset()

    def set_altitude(self, metres: int):
        """
        label:
            en: '%1 altitude (m) %2'
        params:
            metres:
                name: metres
                type: int
                default: '0'
                field: number
                max: '65535'
                min: '0'
        """
        self._driver.set_altitude(metres)

    def get_altitude(self) -> int:
        """
        label:
            en: '%1 altitude (m)'
        """
        return self._driver.get_altitude()

    def firmware_version(self) -> str:
        """
        label:
            en: '%1 firmware version'
        """
        return '%d.%d' % self._driver.firmware_version()

    def soft_reset(self):
        """
        label:
            en: '%1 soft reset'
        """
        self._driver.soft_reset()

    def read_word(self, command: int) -> int:
        """
        label:
            en: '%1 raw read, command %2'
        params:
            command:
                name: command
                type: int
                default: '0'
                field: number
                max: '65535'
                min: '0'
        """
        return self._driver.read_word(command)

    def write_word(self, command: int, value: int):
        """
        label:
            en: '%1 raw write, command %2 value %3'
        params:
            command:
                name: command
                type: int
                default: '0'
                field: number
                max: '65535'
                min: '0'
            value:
                name: value
                type: int
                default: '0'
                field: number
                max: '65535'
                min: '0'
        """
        self._driver.write_word(command, value)
