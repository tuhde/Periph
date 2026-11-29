"""
file     Vcnl4200
time     2026-11-29
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.chips.light.vcnl4200 import VCNL4200Full


class Vcnl4200:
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

    def __init__(self, bus: int = 0, address: int = 81):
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
                default: '81'
                field: number
        """
        connection = I2CConnection(address, bus=bus)
        self._driver = VCNL4200Full(connection)

    def read_proximity(self) -> int:
        """
        label:
            en: '%1 proximity (counts)'
        """
        return self._driver.read_proximity()

    def read_lux(self) -> float:
        """
        label:
            en: '%1 ambient light (lx)'
        """
        return self._driver.read_lux()

    def read_als(self) -> int:
        """
        label:
            en: '%1 raw ALS count'
        """
        return self._driver.read_als()

    def read_white(self) -> int:
        """
        label:
            en: '%1 raw white-channel count'
        """
        return self._driver.read_white()

    def set_als_integration_time(self, milliseconds: int):
        """
        label:
            en: '%1 set ALS integration time (50, 100, 200, 400 ms) %2'
        params:
            milliseconds:
                name: milliseconds
                type: int
                default: '50'
                field: number
                max: '400'
                min: '50'
        """
        self._driver.set_als_integration_time(milliseconds)

    def get_als_integration_time(self) -> int:
        """
        label:
            en: '%1 ALS integration time (ms)'
        """
        return self._driver.get_als_integration_time()

    def set_als_persistence(self, count: int):
        """
        label:
            en: '%1 set ALS persistence (1, 2, 4, 8) %2'
        params:
            count:
                name: count
                type: int
                default: '1'
                field: number
                max: '8'
                min: '1'
        """
        self._driver.set_als_persistence(count)

    def set_als_interrupt_channel(self, white: int):
        """
        label:
            en: '%1 ALS interrupt channel (0 ALS, 1 white) %2'
        params:
            white:
                name: white
                type: int
                default: '0'
                field: number
                max: '1'
                min: '0'
        """
        self._driver.set_als_interrupt_channel(bool(white))

    def als_enable(self):
        """
        label:
            en: '%1 ALS on'
        """
        self._driver.als_enable()

    def als_disable(self):
        """
        label:
            en: '%1 ALS off'
        """
        self._driver.als_disable()

    def set_als_thresholds(self, low: int, high: int):
        """
        label:
            en: '%1 set ALS thresholds (counts) low %2 high %3'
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
        self._driver.set_als_thresholds(low, high)

    def get_als_threshold_low(self) -> int:
        """
        label:
            en: '%1 ALS low threshold (counts)'
        """
        return self._driver.get_als_thresholds()[0]

    def get_als_threshold_high(self) -> int:
        """
        label:
            en: '%1 ALS high threshold (counts)'
        """
        return self._driver.get_als_thresholds()[1]

    def ps_enable(self):
        """
        label:
            en: '%1 proximity on'
        """
        self._driver.ps_enable()

    def ps_disable(self):
        """
        label:
            en: '%1 proximity off'
        """
        self._driver.ps_disable()

    def set_ps_resolution(self, bits: int):
        """
        label:
            en: '%1 set proximity resolution (12 or 16 bit) %2'
        params:
            bits:
                name: bits
                type: int
                default: '16'
                field: number
                max: '16'
                min: '12'
        """
        self._driver.set_ps_resolution(bits)

    def set_ps_duty(self, ratio: int):
        """
        label:
            en: '%1 set IRED duty 1/ (160, 320, 640, 1280) %2'
        params:
            ratio:
                name: ratio
                type: int
                default: '160'
                field: number
                max: '1280'
                min: '160'
        """
        self._driver.set_ps_duty(ratio)

    def set_ps_integration_time(self, t: float):
        """
        label:
            en: '%1 set proximity integration time (1, 1.5, 2, 4, 8, 9 T) %2'
        params:
            t:
                name: t
                type: float
                default: '1'
                field: number
                max: '9'
                min: '1'
        """
        self._driver.set_ps_integration_time(t)

    def set_ps_persistence(self, count: int):
        """
        label:
            en: '%1 set proximity persistence (1–4) %2'
        params:
            count:
                name: count
                type: int
                default: '1'
                field: number
                max: '4'
                min: '1'
        """
        self._driver.set_ps_persistence(count)

    def set_ps_multi_pulse(self, count: int):
        """
        label:
            en: '%1 set IRED pulses (1, 2, 4, 8) %2'
        params:
            count:
                name: count
                type: int
                default: '1'
                field: number
                max: '8'
                min: '1'
        """
        self._driver.set_ps_multi_pulse(count)

    def set_led_current(self, milliamperes: int):
        """
        label:
            en: '%1 set IRED current (50–200 mA) %2'
        params:
            milliamperes:
                name: milliamperes
                type: int
                default: '50'
                field: number
                max: '200'
                min: '50'
        """
        self._driver.set_led_current(milliamperes)

    def set_ps_thresholds(self, low: int, high: int):
        """
        label:
            en: '%1 set proximity thresholds (counts) away %2 close %3'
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
        self._driver.set_ps_thresholds(low, high)

    def get_ps_threshold_low(self) -> int:
        """
        label:
            en: '%1 proximity away threshold (counts)'
        """
        return self._driver.get_ps_thresholds()[0]

    def get_ps_threshold_high(self) -> int:
        """
        label:
            en: '%1 proximity close threshold (counts)'
        """
        return self._driver.get_ps_thresholds()[1]

    def set_ps_cancellation(self, level: int):
        """
        label:
            en: '%1 set proximity cancellation (counts) %2'
        params:
            level:
                name: level
                type: int
                default: '0'
                field: number
                max: '65535'
                min: '0'
        """
        self._driver.set_ps_cancellation(level)

    def set_ps_sunlight(self, cancel: int, double_immunity: int, capability: int, output_ff: int):
        """
        label:
            en: '%1 sunlight cancellation %2 2x immunity %3 1.5x capability %4 output 0xFF %5 (0/1)'
        params:
            cancel:
                name: cancel
                type: int
                default: '0'
                field: number
                max: '1'
                min: '0'
            double_immunity:
                name: double_immunity
                type: int
                default: '0'
                field: number
                max: '1'
                min: '0'
            capability:
                name: capability
                type: int
                default: '0'
                field: number
                max: '1'
                min: '0'
            output_ff:
                name: output_ff
                type: int
                default: '0'
                field: number
                max: '1'
                min: '0'
        """
        self._driver.set_ps_sunlight(bool(cancel), bool(double_immunity), bool(capability), bool(output_ff))

    def set_ps_smart_persistence(self, on: int):
        """
        label:
            en: '%1 smart persistence (0 off, 1 on) %2'
        params:
            on:
                name: on
                type: int
                default: '0'
                field: number
                max: '1'
                min: '0'
        """
        self._driver.set_ps_smart_persistence(bool(on))

    def set_ps_active_force(self, on: int):
        """
        label:
            en: '%1 active-force mode (0 off, 1 on) %2'
        params:
            on:
                name: on
                type: int
                default: '0'
                field: number
                max: '1'
                min: '0'
        """
        self._driver.set_ps_active_force(bool(on))

    def trigger_ps(self) -> int:
        """
        label:
            en: '%1 trigger proximity measurement (counts)'
        """
        return self._driver.trigger_ps()

    def set_ps_logic_output(self, on: int):
        """
        label:
            en: '%1 proximity logic output on INT (0 off, 1 on) %2'
        params:
            on:
                name: on
                type: int
                default: '0'
                field: number
                max: '1'
                min: '0'
        """
        self._driver.set_ps_logic_output(bool(on))

    def device_id(self) -> int:
        """
        label:
            en: '%1 device ID'
        """
        return self._driver.device_id()

    def status(self) -> int:
        """
        label:
            en: '%1 interrupt flags (1 away, 2 close, 16 ALS high, 32 ALS low, 64 sunlight protection, 128 saturated)'
        """
        return self._driver.status()

    def enable_interrupt(self, source: int):
        """
        label:
            en: '%1 enable interrupt (1 away, 2 close, 16 ALS high, 32 ALS low; add to combine) %2'
        params:
            source:
                name: source
                type: int
                default: '3'
                field: number
                max: '51'
                min: '1'
        """
        self._driver.enable_interrupt(source)

    def disable_interrupt(self, source: int):
        """
        label:
            en: '%1 disable interrupt (1 away, 2 close, 16 ALS high, 32 ALS low; add to combine) %2'
        params:
            source:
                name: source
                type: int
                default: '51'
                field: number
                max: '51'
                min: '1'
        """
        self._driver.disable_interrupt(source)

    def poll_interrupt(self) -> int:
        """
        label:
            en: '%1 read and clear interrupt flags'
        """
        return self._driver.poll_interrupt()
