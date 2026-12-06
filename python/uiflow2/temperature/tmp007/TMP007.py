"""
file     TMP007
time     2026-12-06
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.chips.temperature.tmp007 import TMP007Full


class TMP007:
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

    def __init__(self, bus: int = 1, address: int = 64):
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
                default: '64'
                field: number
                min: '64'
                max: '71'
        """
        self._driver = TMP007Full(I2CConnection(address, bus=bus))

    def object_temperature(self) -> float:
        """
        label:
            en: '%1 read object temperature (degC)'
        """
        return self._driver.object_temperature()

    def die_temperature(self) -> float:
        """
        label:
            en: '%1 read die temperature (degC)'
        """
        return self._driver.die_temperature()

    def object_temperature_raw(self) -> int:
        """
        label:
            en: '%1 read raw object temperature'
        """
        return self._driver.object_temperature_raw()

    def die_temperature_raw(self) -> int:
        """
        label:
            en: '%1 read raw die temperature'
        """
        return self._driver.die_temperature_raw()

    def sensor_voltage(self) -> float:
        """
        label:
            en: '%1 read sensor voltage (V)'
        """
        return self._driver.sensor_voltage()

    def set_conversion_rate(self, rate: int = 2):
        """
        label:
            en: '%1 set conversion rate %2'
        params:
            rate:
                name: rate
                type: int
                default: '2'
                field: number
                min: '0'
                max: '7'
        """
        self._driver.set_conversion_rate(rate)

    def conversion_time(self) -> float:
        """
        label:
            en: '%1 read conversion time (s)'
        """
        return self._driver.conversion_time()

    def set_transient_correction(self, enable: int = 1):
        """
        label:
            en: '%1 set transient correction %2'
        params:
            enable:
                name: enable
                type: int
                default: '1'
                field: number
                min: '0'
                max: '1'
        """
        self._driver.set_transient_correction(bool(enable))

    def power_down(self):
        """
        label:
            en: '%1 power down'
        """
        self._driver.power_down()

    def power_up(self):
        """
        label:
            en: '%1 power up'
        """
        self._driver.power_up()

    def reset(self):
        """
        label:
            en: '%1 reset'
        """
        self._driver.reset()

    def data_ready(self) -> bool:
        """
        label:
            en: '%1 conversion ready'
        """
        return self._driver.data_ready()

    def data_valid(self) -> bool:
        """
        label:
            en: '%1 object temperature valid'
        """
        return self._driver.data_valid()

    def read_status(self) -> int:
        """
        label:
            en: '%1 read STATUS'
        """
        return self._driver.read_status()

    def set_object_limits(self, low: float = 20.0, high: float = 40.0):
        """
        label:
            en: '%1 set object limits low %2 high %3'
        params:
            low:
                name: low
                type: float
                default: '20.0'
                field: number
                min: '-256.0'
                max: '255.5'
            high:
                name: high
                type: float
                default: '40.0'
                field: number
                min: '-256.0'
                max: '255.5'
        """
        self._driver.set_object_limits(low, high)

    def get_object_limits(self) -> tuple:
        """
        label:
            en: '%1 read object limits'
        """
        return self._driver.get_object_limits()

    def set_die_limits(self, low: float = 0.0, high: float = 60.0):
        """
        label:
            en: '%1 set die limits low %2 high %3'
        params:
            low:
                name: low
                type: float
                default: '0.0'
                field: number
                min: '-256.0'
                max: '255.5'
            high:
                name: high
                type: float
                default: '60.0'
                field: number
                min: '-256.0'
                max: '255.5'
        """
        self._driver.set_die_limits(low, high)

    def get_die_limits(self) -> tuple:
        """
        label:
            en: '%1 read die limits'
        """
        return self._driver.get_die_limits()

    def set_alert_mode(self, comparator: int = 0):
        """
        label:
            en: '%1 set alert mode %2'
        params:
            comparator:
                name: comparator
                type: int
                default: '0'
                field: number
                min: '0'
                max: '1'
        """
        self._driver.set_alert_mode(bool(comparator))

    def device_id(self) -> int:
        """
        label:
            en: '%1 read device ID'
        """
        return self._driver.device_id()

    def get_coefficients(self) -> dict:
        """
        label:
            en: '%1 read coefficients'
        """
        return self._driver.get_coefficients()

    def enable_interrupt(self, source: int = 8192):
        """
        label:
            en: '%1 enable interrupt source %2'
        params:
            source:
                name: source
                type: int
                default: '8192'
                field: number
                min: '256'
                max: '16384'
        """
        self._driver.enable_interrupt(source)

    def disable_interrupt(self, source: int = 8192):
        """
        label:
            en: '%1 disable interrupt source %2'
        params:
            source:
                name: source
                type: int
                default: '8192'
                field: number
                min: '256'
                max: '16384'
        """
        self._driver.disable_interrupt(source)

    def poll_interrupt(self) -> int:
        """
        label:
            en: '%1 poll interrupt'
        """
        return self._driver.poll_interrupt()
