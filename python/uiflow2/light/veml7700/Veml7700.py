"""
file     Veml7700
time     2026-12-01
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.chips.light.veml7700 import VEML7700Full


class Veml7700:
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

    def __init__(self, bus: int = 0, address: int = 16):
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
                default: '16'
                field: number
        """
        connection = I2CConnection(address, bus=bus)
        self._driver = VEML7700Full(connection)

    def read_lux(self) -> float:
        """
        label:
            en: '%1 illuminance (lx)'
        """
        return self._driver.read_lux()

    def read_raw(self) -> int:
        """
        label:
            en: '%1 ALS count'
        """
        return self._driver.read_raw()

    def read_white(self) -> int:
        """
        label:
            en: '%1 WHITE count'
        """
        return self._driver.read_white()

    def resolution(self) -> float:
        """
        label:
            en: '%1 resolution (lx per count)'
        """
        return self._driver.resolution()

    def set_gain(self, gain: float):
        """
        label:
            en: '%1 set gain (0.125, 0.25, 1, 2) %2'
        params:
            gain:
                name: gain
                type: float
                default: '1'
                field: number
                max: '2'
                min: '0.125'
        """
        self._driver.set_gain(gain)

    def get_gain(self) -> float:
        """
        label:
            en: '%1 gain'
        """
        return self._driver.get_gain()

    def set_integration_time(self, ms: int):
        """
        label:
            en: '%1 set integration time (25, 50, 100, 200, 400, 800 ms) %2'
        params:
            ms:
                name: ms
                type: int
                default: '100'
                field: number
                max: '800'
                min: '25'
        """
        self._driver.set_integration_time(ms)

    def get_integration_time(self) -> int:
        """
        label:
            en: '%1 integration time (ms)'
        """
        return self._driver.get_integration_time()

    def set_persistence(self, count: int):
        """
        label:
            en: '%1 set persistence (1, 2, 4, 8) %2'
        params:
            count:
                name: count
                type: int
                default: '1'
                field: number
                max: '8'
                min: '1'
        """
        self._driver.set_persistence(count)

    def set_thresholds(self, low: int, high: int):
        """
        label:
            en: '%1 set threshold window low %2 high %3 (counts)'
        params:
            low:
                name: low
                type: int
                default: '0'
                field: number
                max: '65535'
                min: '0'
            high:
                name: high
                type: int
                default: '65535'
                field: number
                max: '65535'
                min: '0'
        """
        self._driver.set_thresholds(low, high)

    def get_threshold_low(self) -> int:
        """
        label:
            en: '%1 low threshold (counts)'
        """
        return self._driver.get_thresholds()[0]

    def get_threshold_high(self) -> int:
        """
        label:
            en: '%1 high threshold (counts)'
        """
        return self._driver.get_thresholds()[1]

    def enable_threshold_flags(self, enable: int):
        """
        label:
            en: '%1 threshold flags (0 off, 1 on) %2'
        params:
            enable:
                name: enable
                type: int
                default: '0'
                field: number
                max: '1'
                min: '0'
        """
        self._driver.enable_threshold_flags(bool(enable))

    def read_interrupt_flags(self) -> int:
        """
        label:
            en: '%1 threshold flags (0x8000 low, 0x4000 high)'
        """
        return self._driver.read_interrupt_flags()

    def set_power_saving(self, mode: int, enable: int):
        """
        label:
            en: '%1 power saving mode %2 enable (0 off, 1 on) %3'
        params:
            mode:
                name: mode
                type: int
                default: '1'
                field: number
                max: '4'
                min: '1'
            enable:
                name: enable
                type: int
                default: '1'
                field: number
                max: '1'
                min: '0'
        """
        self._driver.set_power_saving(mode, bool(enable))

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

    def read_id(self) -> int:
        """
        label:
            en: '%1 device ID'
        """
        return self._driver.read_id()

    def auto_range(self) -> float:
        """
        label:
            en: '%1 auto-ranged illuminance (lx)'
        """
        return self._driver.auto_range()
