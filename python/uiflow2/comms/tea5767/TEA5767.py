"""
file     TEA5767
time     2026-11-29
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.chips.comms.tea5767 import TEA5767Full


class TEA5767:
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

    def __init__(self, bus: int = 0, address: int = 96, frequency_mhz: float = 100.0):
        """
        label:
            en: '%1 init bus %2 address %3 frequency_mhz %4'
        params:
            bus:
                name: bus
                type: int
                default: '0'
                field: number
            address:
                name: address
                type: int
                default: '96'
                field: number
            frequency_mhz:
                name: frequency_mhz
                type: float
                default: '100'
                field: number
        """
        connection = I2CConnection(address, bus=bus)
        self._driver = TEA5767Full(connection, frequency_mhz)

    def set_frequency(self, frequency_mhz: float):
        """
        label:
            en: '%1 tune to frequency (MHz) frequency_mhz %2'
        params:
            frequency_mhz:
                name: frequency_mhz
                type: float
                field: number
        """
        self._driver.set_frequency(frequency_mhz)

    def frequency(self) -> float:
        """
        label:
            en: '%1 current frequency (MHz)'
        """
        return self._driver.frequency()

    def mute(self, enable: int):
        """
        label:
            en: '%1 mute (1) / unmute (0) enable %2'
        params:
            enable:
                name: enable
                type: int
                field: number
        """
        self._driver.mute(bool(enable))

    def seek(self, up: int) -> float:
        """
        label:
            en: '%1 seek next station (MHz), up (1) / down (0) up %2'
        params:
            up:
                name: up
                type: int
                field: number
        """
        return self._driver.seek(up=bool(up))

    def set_mono(self, enable: int):
        """
        label:
            en: '%1 force mono (1) / stereo (0) enable %2'
        params:
            enable:
                name: enable
                type: int
                field: number
        """
        self._driver.set_mono(bool(enable))

    def standby(self, enable: int):
        """
        label:
            en: '%1 standby (1) / wake (0) enable %2'
        params:
            enable:
                name: enable
                type: int
                field: number
        """
        self._driver.standby(bool(enable))

    def is_stereo(self) -> int:
        """
        label:
            en: '%1 receiving stereo (1/0)'
        """
        return int(self._driver.is_stereo())

    def signal_level(self) -> int:
        """
        label:
            en: '%1 signal level (0-15)'
        """
        return self._driver.signal_level()
