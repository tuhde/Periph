"""
file     Tsl2591
time     2026-11-29
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.chips.light.tsl2591 import TSL2591Full


class Tsl2591:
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

    def __init__(self, bus: int = 0, address: int = 41):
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
                default: '41'
                field: number
        """
        connection = I2CConnection(address, bus=bus)
        self._driver = TSL2591Full(connection)

    def read(self) -> float:
        """
        label:
            en: '%1 illuminance (lx)'
        """
        return self._driver.read()

    def ch0(self) -> int:
        """
        label:
            en: '%1 channel 0 count (visible + IR)'
        """
        return self._driver.read_raw()[0]

    def ch1(self) -> int:
        """
        label:
            en: '%1 channel 1 count (IR)'
        """
        return self._driver.read_raw()[1]

    def set_gain(self, gain: int):
        """
        label:
            en: '%1 set gain (0 low, 1 medium, 2 high, 3 max) %2'
        params:
            gain:
                name: gain
                type: int
                default: '1'
                field: number
                max: '3'
                min: '0'
        """
        self._driver.set_gain(gain << 4)

    def get_gain(self) -> int:
        """
        label:
            en: '%1 gain (0 low, 1 medium, 2 high, 3 max)'
        """
        return self._driver.get_gain() >> 4

    def set_integration_time(self, atime: int):
        """
        label:
            en: '%1 set integration time (0–5 = 100–600 ms) %2'
        params:
            atime:
                name: atime
                type: int
                default: '0'
                field: number
                max: '5'
                min: '0'
        """
        self._driver.set_integration_time(atime)

    def get_integration_time(self) -> int:
        """
        label:
            en: '%1 integration time setting (0–5)'
        """
        return self._driver.get_integration_time()

    def integration_time(self) -> float:
        """
        label:
            en: '%1 integration time (s)'
        """
        return self._driver.integration_time()

    def auto_gain(self) -> int:
        """
        label:
            en: '%1 auto-gain → gain (0–3)'
        """
        return self._driver.auto_gain() >> 4

    def enable(self):
        """
        label:
            en: '%1 power up'
        """
        self._driver.enable()

    def disable(self):
        """
        label:
            en: '%1 power down'
        """
        self._driver.disable()

    def data_valid(self) -> bool:
        """
        label:
            en: '%1 data valid'
        """
        return self._driver.data_valid()

    def set_thresholds(self, low: int, high: int):
        """
        label:
            en: '%1 threshold window (ch0 counts) low %2 high %3'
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

    def set_no_persist_thresholds(self, low: int, high: int):
        """
        label:
            en: '%1 no-persist window (ch0 counts) low %2 high %3'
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
        self._driver.set_thresholds(low, high, no_persist=True)

    def set_persistence(self, cycles: int):
        """
        label:
            en: '%1 set persistence (cycles 0–60) %2'
        params:
            cycles:
                name: cycles
                type: int
                default: '0'
                field: number
                max: '60'
                min: '0'
        """
        self._driver.set_persistence(cycles)

    def set_sleep_after_interrupt(self, enabled: int):
        """
        label:
            en: '%1 sleep after interrupt (0 off, 1 on) %2'
        params:
            enabled:
                name: enabled
                type: int
                default: '0'
                field: number
                max: '1'
                min: '0'
        """
        self._driver.set_sleep_after_interrupt(bool(enabled))

    def enable_interrupt(self, source: int):
        """
        label:
            en: '%1 enable interrupt (1 ALS, 2 no-persist, 3 both) %2'
        params:
            source:
                name: source
                type: int
                default: '1'
                field: number
                max: '3'
                min: '1'
        """
        self._driver.enable_interrupt(source << 4)

    def disable_interrupt(self, source: int):
        """
        label:
            en: '%1 disable interrupt (1 ALS, 2 no-persist, 3 both) %2'
        params:
            source:
                name: source
                type: int
                default: '3'
                field: number
                max: '3'
                min: '1'
        """
        self._driver.disable_interrupt(source << 4)

    def force_interrupt(self):
        """
        label:
            en: '%1 force interrupt'
        """
        self._driver.force_interrupt()

    def clear_interrupt(self, which: int):
        """
        label:
            en: '%1 clear interrupt (0 ALS, 1 no-persist, 2 both) %2'
        params:
            which:
                name: which
                type: int
                default: '2'
                field: number
                max: '2'
                min: '0'
        """
        self._driver.clear_interrupt(no_persist=which == 1, both=which == 2)

    def poll_interrupt(self) -> int:
        """
        label:
            en: '%1 poll interrupt (1 ALS, 2 no-persist, 3 both)'
        """
        return self._driver.poll_interrupt() >> 4

    def aint(self) -> bool:
        """
        label:
            en: '%1 ALS interrupt pending'
        """
        return self._driver.status()['aint']

    def npintr(self) -> bool:
        """
        label:
            en: '%1 no-persist interrupt pending'
        """
        return self._driver.status()['npintr']

    def device_id(self) -> int:
        """
        label:
            en: '%1 device ID'
        """
        return self._driver.device_id()

    def reset(self):
        """
        label:
            en: '%1 reset'
        """
        self._driver.reset()

    def lux_from_raw(self, ch0: int, ch1: int, gain: int, atime: int) -> float:
        """
        label:
            en: '%1 lux from ch0 %2 ch1 %3 gain (0–3) %4 integration (0–5) %5'
        params:
            ch0:
                name: ch0
                type: int
                default: '0'
                field: number
                max: '65535'
                min: '0'
            ch1:
                name: ch1
                type: int
                default: '0'
                field: number
                max: '65535'
                min: '0'
            gain:
                name: gain
                type: int
                default: '1'
                field: number
                max: '3'
                min: '0'
            atime:
                name: atime
                type: int
                default: '0'
                field: number
                max: '5'
                min: '0'
        """
        return self._driver.lux_from_raw(ch0, ch1, gain << 4, atime)
