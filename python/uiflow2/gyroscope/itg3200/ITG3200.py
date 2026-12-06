"""
file     ITG3200
time     2026-12-06
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.chips.gyroscope.itg3200 import ITG3200Full


class ITG3200:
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

    def __init__(self, bus: int = 1, address: int = 104):
        """
        label:
            en: '%1 init I2C bus %2 address %3'
        params:
            bus:
                name: bus
                type: int
                default: '1'
                field: number
                min: '0'
                max: '7'
            address:
                name: address
                type: int
                default: '104'
                field: number
                min: '104'
                max: '105'
        """
        self._driver = ITG3200Full(I2CConnection(address, bus=bus))

    def read_gyro(self) -> tuple:
        """
        label:
            en: '%1 read angular rate (deg/s)'
        """
        return self._driver.read_gyro()

    def read_raw(self) -> tuple:
        """
        label:
            en: '%1 read raw angular rate'
        """
        return self._driver.read_raw()

    def read_temperature(self) -> float:
        """
        label:
            en: '%1 read temperature (degC)'
        """
        return self._driver.read_temperature()

    def read_all(self) -> tuple:
        """
        label:
            en: '%1 read all'
        """
        return self._driver.read_all()

    def set_sample_rate(self, hz: float = 100.0):
        """
        label:
            en: '%1 set sample rate %2 Hz'
        params:
            hz:
                name: hz
                type: float
                default: '100.0'
                field: number
                min: '1.0'
                max: '8000.0'
        """
        self._driver.set_sample_rate(hz)

    def get_sample_rate(self) -> float:
        """
        label:
            en: '%1 sample rate (Hz)'
        """
        return self._driver.get_sample_rate()

    def set_dlpf(self, bandwidth: int = 0):
        """
        label:
            en: '%1 set low-pass bandwidth code %2'
        params:
            bandwidth:
                name: bandwidth
                type: int
                default: '0'
                field: number
                min: '0'
                max: '6'
        """
        self._driver.set_dlpf([256, 188, 98, 42, 20, 10, 5][bandwidth])

    def set_clock_source(self, source: int = 1):
        """
        label:
            en: '%1 set clock source %2'
        params:
            source:
                name: source
                type: int
                default: '1'
                field: number
                min: '0'
                max: '5'
        """
        self._driver.set_clock_source(source)

    def set_standby(self, x: int = 0, y: int = 0, z: int = 0):
        """
        label:
            en: '%1 set standby x %2 y %3 z %4'
        params:
            x:
                name: x
                type: int
                default: '0'
                field: number
                min: '0'
                max: '1'
            y:
                name: y
                type: int
                default: '0'
                field: number
                min: '0'
                max: '1'
            z:
                name: z
                type: int
                default: '0'
                field: number
                min: '0'
                max: '1'
        """
        self._driver.set_standby(bool(x), bool(y), bool(z))

    def sleep(self):
        """
        label:
            en: '%1 sleep'
        """
        self._driver.sleep()

    def wake(self):
        """
        label:
            en: '%1 wake'
        """
        self._driver.wake()

    def reset(self):
        """
        label:
            en: '%1 reset'
        """
        self._driver.reset()

    def calibrate(self, samples: int = 100) -> tuple:
        """
        label:
            en: '%1 calibrate with %2 samples'
        params:
            samples:
                name: samples
                type: int
                default: '100'
                field: number
                min: '1'
                max: '1000'
        """
        return self._driver.calibrate(samples)

    def set_offset(self, x: float = 0.0, y: float = 0.0, z: float = 0.0):
        """
        label:
            en: '%1 set offset x %2 y %3 z %4'
        params:
            x:
                name: x
                type: float
                default: '0.0'
                field: number
            y:
                name: y
                type: float
                default: '0.0'
                field: number
            z:
                name: z
                type: float
                default: '0.0'
                field: number
        """
        self._driver.set_offset(x, y, z)

    def get_offset(self) -> tuple:
        """
        label:
            en: '%1 read offset'
        """
        return self._driver.get_offset()

    def who_am_i(self) -> int:
        """
        label:
            en: '%1 read WHO_AM_I'
        """
        return self._driver.who_am_i()

    def configure_interrupt(self, active_low: int = 0, open_drain: int = 0, latch: int = 1, any_read_clear: int = 1):
        """
        label:
            en: '%1 configure INT active_low %2 open_drain %3 latch %4 any_read_clear %5'
        params:
            active_low:
                name: active_low
                type: int
                default: '0'
                field: number
                min: '0'
                max: '1'
            open_drain:
                name: open_drain
                type: int
                default: '0'
                field: number
                min: '0'
                max: '1'
            latch:
                name: latch
                type: int
                default: '1'
                field: number
                min: '0'
                max: '1'
            any_read_clear:
                name: any_read_clear
                type: int
                default: '1'
                field: number
                min: '0'
                max: '1'
        """
        self._driver.configure_interrupt(bool(active_low), bool(open_drain), bool(latch), bool(any_read_clear))

    def enable_interrupt(self, source: int = 1):
        """
        label:
            en: '%1 enable interrupt source %2'
        params:
            source:
                name: source
                type: int
                default: '1'
                field: number
                min: '1'
                max: '4'
        """
        self._driver.enable_interrupt(source)

    def disable_interrupt(self, source: int = 1):
        """
        label:
            en: '%1 disable interrupt source %2'
        params:
            source:
                name: source
                type: int
                default: '1'
                field: number
                min: '1'
                max: '4'
        """
        self._driver.disable_interrupt(source)

    def poll_interrupt(self) -> int:
        """
        label:
            en: '%1 poll interrupt'
        """
        return self._driver.poll_interrupt()
