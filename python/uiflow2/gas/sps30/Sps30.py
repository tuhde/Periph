"""
file     Sps30
time     2026-12-03
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.chips.gas.sps30 import SPS30Full


class Sps30:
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

    def __init__(self, bus: int = 0, address: int = 105):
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
                default: '105'
                field: number
        """
        connection = I2CConnection(address, bus=bus)
        self._driver = SPS30Full(connection)
        self._m = {}

    def read(self):
        """
        label:
            en: '%1 measure (waits for next sample)'
        """
        self._m = self._driver.read_all()

    def pm1_0(self) -> float:
        """
        label:
            en: '%1 PM1.0 (ug/m3)'
        """
        return self._m.get('pm1_0', 0.0)

    def pm2_5(self) -> float:
        """
        label:
            en: '%1 PM2.5 (ug/m3)'
        """
        return self._m.get('pm2_5', 0.0)

    def pm4_0(self) -> float:
        """
        label:
            en: '%1 PM4.0 (ug/m3)'
        """
        return self._m.get('pm4_0', 0.0)

    def pm10(self) -> float:
        """
        label:
            en: '%1 PM10 (ug/m3)'
        """
        return self._m.get('pm10', 0.0)

    def nc0_5(self) -> float:
        """
        label:
            en: '%1 particles < 0.5 um (1/cm3)'
        """
        return self._m.get('nc0_5', 0.0)

    def nc1_0(self) -> float:
        """
        label:
            en: '%1 particles < 1.0 um (1/cm3)'
        """
        return self._m.get('nc1_0', 0.0)

    def nc2_5(self) -> float:
        """
        label:
            en: '%1 particles < 2.5 um (1/cm3)'
        """
        return self._m.get('nc2_5', 0.0)

    def nc4_0(self) -> float:
        """
        label:
            en: '%1 particles < 4.0 um (1/cm3)'
        """
        return self._m.get('nc4_0', 0.0)

    def nc10(self) -> float:
        """
        label:
            en: '%1 particles < 10 um (1/cm3)'
        """
        return self._m.get('nc10', 0.0)

    def typical_size_um(self) -> float:
        """
        label:
            en: '%1 typical particle size (um)'
        """
        return self._m.get('typical_size_um', 0.0)

    def data_ready(self) -> bool:
        """
        label:
            en: '%1 new data ready'
        """
        return self._driver.data_ready()

    def start(self):
        """
        label:
            en: '%1 start measurement (fan on)'
        """
        self._driver.start()

    def stop(self):
        """
        label:
            en: '%1 stop measurement (idle)'
        """
        self._driver.stop()

    def set_cleaning_interval(self, seconds: int):
        """
        label:
            en: '%1 set auto-cleaning interval (permanent) s %2'
        params:
            seconds:
                name: seconds
                type: int
                default: '604800'
                field: number
                min: '0'
        """
        self._driver.set_cleaning_interval(seconds)

    def get_cleaning_interval(self) -> int:
        """
        label:
            en: '%1 auto-cleaning interval (s)'
        """
        return self._driver.get_cleaning_interval()

    def start_fan_cleaning(self):
        """
        label:
            en: '%1 fan cleaning (10 s)'
        """
        self._driver.start_fan_cleaning()

    def article_code(self) -> str:
        """
        label:
            en: '%1 article code'
        """
        return self._driver.article_code()

    def serial_number(self) -> str:
        """
        label:
            en: '%1 serial number'
        """
        return self._driver.serial_number()

    def reset(self):
        """
        label:
            en: '%1 reset (idle)'
        """
        self._driver.reset()

    def read_word(self, pointer: int) -> int:
        """
        label:
            en: '%1 raw read, pointer %2'
        params:
            pointer:
                name: pointer
                type: int
                default: '514'
                field: number
                max: '65535'
                min: '0'
        """
        return int.from_bytes(self._driver.read_word(pointer), 'big')

    def write_command(self, pointer: int):
        """
        label:
            en: '%1 raw command, pointer %2'
        params:
            pointer:
                name: pointer
                type: int
                default: '260'
                field: number
                max: '65535'
                min: '0'
        """
        self._driver.write_command(pointer)
