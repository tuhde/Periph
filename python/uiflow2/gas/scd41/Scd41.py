"""
file     Scd41
time     2026-11-30
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.chips.gas.scd41 import SCD41Full


class Scd41:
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

    def __init__(self, bus: int = 0, address: int = 98):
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
                default: '98'
                field: number
        """
        connection = I2CConnection(address, bus=bus)
        self._driver = SCD41Full(connection)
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
            en: '%1 read ready sample'
        """
        co2, t, rh = self._driver.read_measurement()
        self._m = {'co2_ppm': co2, 'temperature_c': t, 'humidity_rh': rh}

    def start_periodic(self):
        """
        label:
            en: '%1 start periodic (5 s)'
        """
        self._driver.start_periodic()

    def start_low_power_periodic(self):
        """
        label:
            en: '%1 start low-power periodic (30 s)'
        """
        self._driver.start_low_power_periodic()

    def stop_periodic(self):
        """
        label:
            en: '%1 stop'
        """
        self._driver.stop_periodic()

    def measure_single_shot(self):
        """
        label:
            en: '%1 single-shot measurement (5 s)'
        """
        co2, t, rh = self._driver.measure_single_shot()
        self._m = {'co2_ppm': co2, 'temperature_c': t, 'humidity_rh': rh}

    def measure_single_shot_rht_only(self):
        """
        label:
            en: '%1 single-shot temperature/humidity (50 ms)'
        """
        t, rh = self._driver.measure_single_shot_rht_only()
        self._m = {'co2_ppm': 0.0, 'temperature_c': t, 'humidity_rh': rh}

    def set_temperature_offset(self, kelvin: float):
        """
        label:
            en: '%1 temperature offset (K) %2'
        params:
            kelvin:
                name: kelvin
                type: float
                default: '4.0'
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

    def set_ambient_pressure(self, pressure_pa: int):
        """
        label:
            en: '%1 ambient pressure (Pa) %2'
        params:
            pressure_pa:
                name: pressure_pa
                type: int
                default: '101325'
                field: number
        """
        self._driver.set_ambient_pressure(pressure_pa)

    def set_auto_calibration(self, enabled: int):
        """
        label:
            en: '%1 auto calibration (0/1) %2'
        params:
            enabled:
                name: enabled
                type: int
                default: '1'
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

    def force_recalibration(self, ppm: int) -> int:
        """
        label:
            en: '%1 forced recalibration to (ppm) %2, correction'
        params:
            ppm:
                name: ppm
                type: int
                default: '420'
                field: number
                max: '65535'
                min: '0'
        """
        return self._driver.force_recalibration(ppm)

    def persist_settings(self):
        """
        label:
            en: '%1 persist settings (EEPROM)'
        """
        self._driver.persist_settings()

    def serial_number(self) -> str:
        """
        label:
            en: '%1 serial number'
        """
        return '%012x' % self._driver.serial_number()

    def self_test(self) -> bool:
        """
        label:
            en: '%1 self test passed (10 s)'
        """
        return self._driver.self_test()

    def factory_reset(self):
        """
        label:
            en: '%1 factory reset'
        """
        self._driver.factory_reset()

    def reinit(self):
        """
        label:
            en: '%1 reinit'
        """
        self._driver.reinit()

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
