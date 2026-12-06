"""
file     STDS75
time     2026-12-03
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.chips.temperature.stds75 import STDS75Full


class STDS75:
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

    def __init__(self, bus: int = 0, address: int = 72):
        """
        label:
            en: '%1 init bus %2 address (72-79) %3'
        params:
            bus:
                name: bus
                type: int
                default: '0'
                field: number
            address:
                name: address
                type: int
                default: '72'
                field: number
                min: '72'
                max: '79'
        """
        connection = I2CConnection(address, bus=bus)
        self._driver = STDS75Full(connection)

    def read_temperature(self) -> float:
        """
        label:
            en: '%1 temperature (°C)'
        """
        return self._driver.read_temperature()

    def read_raw(self) -> int:
        """
        label:
            en: '%1 raw count'
        """
        return self._driver.read_raw()

    def read_config(self) -> int:
        """
        label:
            en: '%1 CONF register'
        """
        return self._driver.read_config()

    def write_config(self, value: int):
        """
        label:
            en: '%1 write CONF %2'
        params:
            value:
                name: value
                type: int
                default: '0'
                field: number
                min: '0'
                max: '127'
        """
        self._driver.write_config(value)

    def set_resolution(self, bits: int):
        """
        label:
            en: '%1 set resolution (9-12 bit) %2'
        params:
            bits:
                name: bits
                type: int
                default: '9'
                field: number
                min: '9'
                max: '12'
        """
        self._driver.set_resolution(bits)

    def get_resolution(self) -> int:
        """
        label:
            en: '%1 resolution (bit)'
        """
        return self._driver.get_resolution()

    def conversion_time(self) -> float:
        """
        label:
            en: '%1 conversion time (s)'
        """
        return self._driver.conversion_time()

    def set_tos(self, celsius: float):
        """
        label:
            en: '%1 set TOS (°C) %2'
        params:
            celsius:
                name: celsius
                type: float
                default: '80.0'
                field: number
        """
        self._driver.set_tos(celsius)

    def get_tos(self) -> float:
        """
        label:
            en: '%1 TOS (°C)'
        """
        return self._driver.get_tos()

    def set_thys(self, celsius: float):
        """
        label:
            en: '%1 set THYS (°C) %2'
        params:
            celsius:
                name: celsius
                type: float
                default: '75.0'
                field: number
        """
        self._driver.set_thys(celsius)

    def get_thys(self) -> float:
        """
        label:
            en: '%1 THYS (°C)'
        """
        return self._driver.get_thys()

    def set_fault_tolerance(self, count: int):
        """
        label:
            en: '%1 set fault tolerance (1/2/4/6) %2'
        params:
            count:
                name: count
                type: int
                default: '1'
                field: number
                min: '1'
                max: '6'
        """
        self._driver.set_fault_tolerance(count)

    def set_polarity(self, active_high: int):
        """
        label:
            en: '%1 OS polarity (0=active low 1=active high) %2'
        params:
            active_high:
                name: active_high
                type: int
                default: '0'
                field: number
                min: '0'
                max: '1'
        """
        self._driver.set_polarity(bool(active_high))

    def set_thermostat_mode(self, interrupt: int):
        """
        label:
            en: '%1 OS mode (0=comparator 1=interrupt) %2'
        params:
            interrupt:
                name: interrupt
                type: int
                default: '0'
                field: number
                min: '0'
                max: '1'
        """
        self._driver.set_thermostat_mode(bool(interrupt))

    def shutdown(self):
        """
        label:
            en: '%1 shut down'
        """
        self._driver.shutdown()

    def wake(self):
        """
        label:
            en: '%1 wake'
        """
        self._driver.wake()

    def is_shutdown(self) -> bool:
        """
        label:
            en: '%1 shut down?'
        """
        return self._driver.is_shutdown()

    def poll_interrupt(self) -> bool:
        """
        label:
            en: '%1 poll interrupt (OS active?)'
        """
        return self._driver.poll_interrupt()
