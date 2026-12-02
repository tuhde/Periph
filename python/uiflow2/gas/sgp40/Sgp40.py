"""
file     Sgp40
time     2026-12-02
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.chips.gas.sgp40 import SGP40Full


class Sgp40:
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

    def __init__(self, bus: int = 0, address: int = 89):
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
                default: '89'
                field: number
        """
        self._bus = bus
        connection = I2CConnection(address, bus=bus)
        self._driver = SGP40Full(connection)
        self._m = {}

    def read(self):
        """
        label:
            en: '%1 measure VOC (call every 1 s)'
        """
        self._m = self._driver.read()

    def voc_raw(self) -> int:
        """
        label:
            en: '%1 raw signal (ticks)'
        """
        return self._m.get('voc_raw', 0)

    def voc_index(self) -> int:
        """
        label:
            en: '%1 VOC index'
        """
        return self._m.get('voc_index', 0)

    def read_raw(self) -> int:
        """
        label:
            en: '%1 measure raw signal (ticks)'
        """
        return self._driver.read_raw()

    def read_voc_index(self) -> int:
        """
        label:
            en: '%1 measure VOC index'
        """
        return self._driver.read_voc_index()

    def set_compensation(self, humidity_rh: float, temperature_c: float):
        """
        label:
            en: '%1 compensation %RH %2 and C %3'
        params:
            humidity_rh:
                name: humidity_rh
                type: float
                default: '50'
                field: number
                max: '100'
                min: '0'
            temperature_c:
                name: temperature_c
                type: float
                default: '25'
                field: number
                max: '130'
                min: '-45'
        """
        self._driver.set_compensation(humidity_rh, temperature_c)

    def default_compensation(self):
        """
        label:
            en: '%1 default compensation (50 %RH, 25 C)'
        """
        self._driver.set_compensation(None, None)

    def reset_algorithm(self):
        """
        label:
            en: '%1 reset VOC algorithm'
        """
        self._driver.reset_algorithm()

    def self_test(self) -> bool:
        """
        label:
            en: '%1 self test passed'
        """
        return self._driver.self_test()

    def heater_off(self):
        """
        label:
            en: '%1 heater off'
        """
        self._driver.heater_off()

    def serial_number(self) -> str:
        """
        label:
            en: '%1 serial number'
        """
        return '%012x' % self._driver.serial_number()

    def soft_reset(self):
        """
        label:
            en: '%1 general-call soft reset (whole bus)'
        """
        self._driver.soft_reset(I2CConnection(0x00, bus=self._bus))

    def read_word(self, command: int) -> int:
        """
        label:
            en: '%1 raw read, command %2'
        params:
            command:
                name: command
                type: int
                default: '0'
                field: number
                max: '65535'
                min: '0'
        """
        return self._driver.read_word(command)

    def write_command(self, command: int, word: int):
        """
        label:
            en: '%1 raw write, command %2 word %3'
        params:
            command:
                name: command
                type: int
                default: '0'
                field: number
                max: '65535'
                min: '0'
            word:
                name: word
                type: int
                default: '0'
                field: number
                max: '65535'
                min: '0'
        """
        self._driver.write_command(command, bytes([(word >> 8) & 0xFF, word & 0xFF]))
