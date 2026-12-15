"""
file     Si4703
time     2026-12-15
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.connection.output_pin import MicroPythonOutputPin
from periph.chips.comms.si4703 import Si4703Full


class Si4703:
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

    def __init__(self, bus: int = 0, address: int = 16, rst_pin: int = -1, frequency_mhz: float = 100.0, volume: int = 8):
        """
        label:
            en: '%1 init bus %2 address %3 rst_pin (-1 = already reset) %4 frequency_mhz %5 volume %6'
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
            rst_pin:
                name: rst_pin
                type: int
                default: '-1'
                field: number
            frequency_mhz:
                name: frequency_mhz
                type: float
                default: '100'
                field: number
            volume:
                name: volume
                type: int
                default: '8'
                field: number
        """
        if rst_pin >= 0:
            Si4703Full.reset_2wire(MicroPythonOutputPin(rst_pin))
        connection = I2CConnection(address, bus=bus)
        self._driver = Si4703Full(connection, frequency_mhz, volume)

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

    def set_volume(self, level: int):
        """
        label:
            en: '%1 set volume (0-15) level %2'
        params:
            level:
                name: level
                type: int
                field: number
        """
        self._driver.set_volume(level)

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
            en: '%1 seek next station (MHz, 0 if none), up (1) / down (0) up %2'
        params:
            up:
                name: up
                type: int
                field: number
        """
        result = self._driver.seek(up=bool(up))
        return 0.0 if result is None else result

    def signal_strength(self) -> int:
        """
        label:
            en: '%1 signal strength (dBuV)'
        """
        return self._driver.signal_strength()

    def is_stereo(self) -> int:
        """
        label:
            en: '%1 receiving stereo (1) / mono (0)'
        """
        return 1 if self._driver.is_stereo() else 0

    def set_mono(self, enable: int):
        """
        label:
            en: '%1 force mono (1) / allow stereo (0) enable %2'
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
            en: '%1 standby (1) / wake up (0) enable %2'
        params:
            enable:
                name: enable
                type: int
                field: number
        """
        self._driver.standby(bool(enable))
