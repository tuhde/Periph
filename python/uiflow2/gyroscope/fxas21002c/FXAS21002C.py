"""
file     FXAS21002C
time     2026-12-06
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.chips.gyroscope.fxas21002c import FXAS21002CFull


class FXAS21002C:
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

    def __init__(self, bus: int = 1, address: int = 32):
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
                default: '32'
                field: number
                min: '0'
                max: '127'
        """
        self._driver = FXAS21002CFull(I2CConnection(address, bus=bus))

    def gyro(self) -> tuple:
        """
        label:
            en: '%1 read angular rate (rad/s)'
        """
        return self._driver.gyro()

    def configure(self, odr: int = 3, full_scale: int = 0, bandwidth: int = 0, double_range: int = 0):
        """
        label:
            en: '%1 configure ODR %2 full_scale %3 bandwidth %4 double_range %5'
        params:
            odr:
                name: odr
                type: int
                default: '3'
                field: number
                min: '0'
                max: '6'
            full_scale:
                name: full_scale
                type: int
                default: '0'
                field: number
                min: '0'
                max: '3'
            bandwidth:
                name: bandwidth
                type: int
                default: '0'
                field: number
                min: '0'
                max: '2'
            double_range:
                name: double_range
                type: int
                default: '0'
                field: number
                min: '0'
                max: '1'
        """
        self._driver.configure(odr=[800, 400, 200, 100, 50, 25, 12.5][odr], full_scale=[250, 500, 1000, 2000][full_scale], bandwidth=bandwidth, double_range=bool(double_range))

    def gyro_raw(self) -> tuple:
        """
        label:
            en: '%1 read raw angular rate'
        """
        return self._driver.gyro_raw()

    def gyro_dps(self) -> tuple:
        """
        label:
            en: '%1 read angular rate (deg/s)'
        """
        return self._driver.gyro_dps()

    def temperature(self) -> int:
        """
        label:
            en: '%1 read temperature (degC)'
        """
        return self._driver.temperature()

    def data_ready(self) -> bool:
        """
        label:
            en: '%1 data ready'
        """
        return self._driver.data_ready()

    def read_status(self) -> int:
        """
        label:
            en: '%1 read DR_STATUS'
        """
        return self._driver.read_status()

    def set_mode(self, mode: int = 2):
        """
        label:
            en: '%1 set mode %2'
        params:
            mode:
                name: mode
                type: int
                default: '2'
                field: number
                min: '0'
                max: '2'
        """
        self._driver.set_mode(['standby', 'ready', 'active'][mode])

    def reset(self):
        """
        label:
            en: '%1 reset'
        """
        self._driver.reset()

    def self_test(self) -> tuple:
        """
        label:
            en: '%1 self-test'
        """
        return self._driver.self_test()

    def set_high_pass(self, enable: int = 1, cutoff: int = 0):
        """
        label:
            en: '%1 set high-pass enable %2 cutoff %3'
        params:
            enable:
                name: enable
                type: int
                default: '1'
                field: number
                min: '0'
                max: '1'
            cutoff:
                name: cutoff
                type: int
                default: '0'
                field: number
                min: '0'
                max: '3'
        """
        self._driver.set_high_pass(bool(enable), cutoff)

    def set_fifo(self, mode: int = 1, watermark: int = 10):
        """
        label:
            en: '%1 set FIFO mode %2 watermark %3'
        params:
            mode:
                name: mode
                type: int
                default: '1'
                field: number
                min: '0'
                max: '2'
            watermark:
                name: watermark
                type: int
                default: '10'
                field: number
                min: '0'
                max: '32'
        """
        self._driver.set_fifo(['off', 'circular', 'stop'][mode], watermark)

    def fifo_count(self) -> int:
        """
        label:
            en: '%1 FIFO sample count'
        """
        return self._driver.fifo_count()

    def read_fifo(self) -> list:
        """
        label:
            en: '%1 read FIFO samples'
        """
        return self._driver.read_fifo()

    def set_wrap_to_one(self, enable: int = 0):
        """
        label:
            en: '%1 set wrap-to-one %2'
        params:
            enable:
                name: enable
                type: int
                default: '0'
                field: number
                min: '0'
                max: '1'
        """
        self._driver.set_wrap_to_one(bool(enable))

    def set_rate_threshold(self, threshold_dps: float = 100.0, count: int = 5, latch: int = 0):
        """
        label:
            en: '%1 set rate threshold %2 dps count %3 latch %4'
        params:
            threshold_dps:
                name: threshold_dps
                type: float
                default: '100.0'
                field: number
            count:
                name: count
                type: int
                default: '5'
                field: number
                min: '0'
                max: '255'
            latch:
                name: latch
                type: int
                default: '0'
                field: number
                min: '0'
                max: '1'
        """
        self._driver.set_rate_threshold(threshold_dps, 'xyz', count, bool(latch))

    def read_rate_threshold(self) -> int:
        """
        label:
            en: '%1 read RT_SRC'
        """
        return self._driver.read_rate_threshold()

    def set_interrupt_pin(self, active_high: int = 0, open_drain: int = 0):
        """
        label:
            en: '%1 set INT pins active_high %2 open_drain %3'
        params:
            active_high:
                name: active_high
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
        """
        self._driver.set_interrupt_pin(bool(active_high), bool(open_drain))

    def enable_interrupt(self, source: int = 1, pin: int = 1):
        """
        label:
            en: '%1 enable interrupt source %2 pin %3'
        params:
            source:
                name: source
                type: int
                default: '1'
                field: number
                min: '1'
                max: '4'
            pin:
                name: pin
                type: int
                default: '1'
                field: number
                min: '1'
                max: '2'
        """
        self._driver.enable_interrupt(source, pin)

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

    def who_am_i(self) -> int:
        """
        label:
            en: '%1 read WHO_AM_I'
        """
        return self._driver.who_am_i()
