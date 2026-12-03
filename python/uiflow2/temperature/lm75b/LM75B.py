"""
file     LM75B
time     2026-12-03
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.chips.temperature.lm75b import LM75BFull


class LM75B:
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
        self._driver = LM75BFull(connection)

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
            en: '%1 Conf register'
        """
        return self._driver.read_config()

    def write_config(self, value: int):
        """
        label:
            en: '%1 write Conf %2'
        params:
            value:
                name: value
                type: int
                default: '0'
                field: number
                min: '0'
                max: '31'
        """
        self._driver.write_config(value)

    def set_tos(self, celsius: float):
        """
        label:
            en: '%1 set Tos (°C) %2'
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
            en: '%1 Tos (°C)'
        """
        return self._driver.get_tos()

    def set_thyst(self, celsius: float):
        """
        label:
            en: '%1 set Thyst (°C) %2'
        params:
            celsius:
                name: celsius
                type: float
                default: '75.0'
                field: number
        """
        self._driver.set_thyst(celsius)

    def get_thyst(self) -> float:
        """
        label:
            en: '%1 Thyst (°C)'
        """
        return self._driver.get_thyst()

    def set_fault_queue(self, count: int):
        """
        label:
            en: '%1 set fault queue (1/2/4/6) %2'
        params:
            count:
                name: count
                type: int
                default: '1'
                field: number
                min: '1'
                max: '6'
        """
        self._driver.set_fault_queue(count)

    def set_os_polarity(self, active_high: int):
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
        self._driver.set_os_polarity(bool(active_high))

    def set_os_mode(self, interrupt: int):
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
        self._driver.set_os_mode(bool(interrupt))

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
