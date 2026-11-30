"""
file     Veml6070
time     2026-11-30
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.chips.light.veml6070 import VEML6070Full


class Veml6070:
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

    def __init__(self, bus: int = 0):
        """
        label:
            en: '%1 init bus %2'
        params:
            bus:
                name: bus
                type: int
                default: '0'
                field: number
        """
        self._driver = VEML6070Full(I2CConnection(0x38, bus=bus), I2CConnection(0x39, bus=bus), I2CConnection(0x18, bus=bus))
        self._driver.init()

    def uva(self) -> int:
        """
        label:
            en: '%1 UVA (steps)'
        """
        return self._driver.read_uva()

    def irradiance(self, rset_kohm: float = 300.0) -> float:
        """
        label:
            en: '%1 UVA irradiance (W/m²) RSET (kΩ) %2'
        params:
            rset_kohm:
                name: rset_kohm
                type: float
                default: '300.0'
                field: number
                min: '1'
        """
        return self._driver.read_irradiance(rset_kohm)

    def set_integration_time(self, factor: float = 1.0):
        """
        label:
            en: '%1 integration time (0.5, 1, 2, 4 T) %2'
        params:
            factor:
                name: factor
                type: float
                default: '1.0'
                field: number
                max: '4'
                min: '0.5'
        """
        self._driver.set_integration_time(factor)

    def integration_time(self) -> float:
        """
        label:
            en: '%1 integration time (T)'
        """
        return self._driver.get_integration_time()

    def refresh_time(self, rset_kohm: float = 300.0) -> float:
        """
        label:
            en: '%1 refresh time (s) RSET (kΩ) %2'
        params:
            rset_kohm:
                name: rset_kohm
                type: float
                default: '300.0'
                field: number
                min: '1'
        """
        return self._driver.refresh_time(rset_kohm)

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

    def set_ack(self, enabled: int = 1, threshold_steps: int = 102):
        """
        label:
            en: '%1 ACK output (1=on 0=off) %2 threshold (102 or 145 steps) %3'
        params:
            enabled:
                name: enabled
                type: int
                default: '1'
                field: number
                max: '1'
                min: '0'
            threshold_steps:
                name: threshold_steps
                type: int
                default: '102'
                field: number
                max: '145'
                min: '102'
        """
        self._driver.set_ack(bool(enabled), threshold_steps)

    def command(self) -> int:
        """
        label:
            en: '%1 command byte'
        """
        return self._driver.command()

    def poll_interrupt(self) -> int:
        """
        label:
            en: '%1 ACK asserted (reads ARA)'
        """
        return self._driver.poll_interrupt()

    def enable_interrupt(self, threshold_steps: int = 102):
        """
        label:
            en: '%1 enable ACK interrupt threshold (102 or 145 steps) %2'
        params:
            threshold_steps:
                name: threshold_steps
                type: int
                default: '102'
                field: number
                max: '145'
                min: '102'
        """
        self._driver.enable_interrupt(threshold_steps)

    def disable_interrupt(self):
        """
        label:
            en: '%1 disable ACK interrupt'
        """
        self._driver.disable_interrupt()
