"""
file     Sgp30
time     2026-12-01
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.chips.gas.sgp30 import SGP30Full


class Sgp30:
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

    def __init__(self, bus: int = 0, address: int = 88):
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
                default: '88'
                field: number
        """
        self._bus = bus
        connection = I2CConnection(address, bus=bus)
        self._driver = SGP30Full(connection)
        self._m = {}
        self._raw = (0, 0)
        self._baseline = (0, 0)

    def read(self):
        """
        label:
            en: '%1 measure air quality (call every 1 s)'
        """
        self._m = self._driver.read()

    def co2eq(self) -> int:
        """
        label:
            en: '%1 CO2eq (ppm)'
        """
        return self._m.get('co2eq_ppm', 0)

    def tvoc(self) -> int:
        """
        label:
            en: '%1 TVOC (ppb)'
        """
        return self._m.get('tvoc_ppb', 0)

    def read_co2eq(self) -> int:
        """
        label:
            en: '%1 measure CO2eq (ppm)'
        """
        return self._driver.read_co2eq()

    def read_tvoc(self) -> int:
        """
        label:
            en: '%1 measure TVOC (ppb)'
        """
        return self._driver.read_tvoc()

    def read_raw(self):
        """
        label:
            en: '%1 measure raw signals'
        """
        self._raw = self._driver.read_raw()

    def h2(self) -> int:
        """
        label:
            en: '%1 raw H2 signal'
        """
        return self._raw[0]

    def ethanol(self) -> int:
        """
        label:
            en: '%1 raw ethanol signal'
        """
        return self._raw[1]

    def get_baseline(self):
        """
        label:
            en: '%1 read baseline'
        """
        self._baseline = self._driver.get_baseline()

    def baseline_co2eq(self) -> int:
        """
        label:
            en: '%1 baseline CO2eq'
        """
        return self._baseline[0]

    def baseline_tvoc(self) -> int:
        """
        label:
            en: '%1 baseline TVOC'
        """
        return self._baseline[1]

    def set_baseline(self, co2eq: int, tvoc: int):
        """
        label:
            en: '%1 restore baseline CO2eq %2 TVOC %3'
        params:
            co2eq:
                name: co2eq
                type: int
                default: '0'
                field: number
                max: '65535'
                min: '0'
            tvoc:
                name: tvoc
                type: int
                default: '0'
                field: number
                max: '65535'
                min: '0'
        """
        self._driver.set_baseline(co2eq, tvoc)

    def set_humidity(self, absolute_humidity_g_m3: float):
        """
        label:
            en: '%1 absolute humidity (g/m3, 0 = off) %2'
        params:
            absolute_humidity_g_m3:
                name: absolute_humidity_g_m3
                type: float
                default: '11.57'
                field: number
                max: '255.99'
                min: '0'
        """
        self._driver.set_humidity(absolute_humidity_g_m3)

    def set_humidity_from_rh(self, humidity_rh: float, temperature_c: float):
        """
        label:
            en: '%1 humidity from %RH %2 and C %3'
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
        """
        self._driver.set_humidity_from_rh(humidity_rh, temperature_c)

    def init_air_quality(self):
        """
        label:
            en: '%1 init air quality (15 s warm-up)'
        """
        self._driver.init_air_quality()

    def self_test(self) -> bool:
        """
        label:
            en: '%1 self test passed'
        """
        return self._driver.self_test()

    def feature_set(self) -> int:
        """
        label:
            en: '%1 feature set'
        """
        return self._driver.feature_set()

    def serial_id(self) -> str:
        """
        label:
            en: '%1 serial ID'
        """
        return '%012x' % self._driver.serial_id()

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
