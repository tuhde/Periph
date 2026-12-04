"""
file     Mlx90632
time     2026-12-04
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.chips.temperature.mlx90632 import MLX90632Full


class Mlx90632:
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

    def __init__(self, bus: int = 0, address: int = 58):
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
                default: '58'
                field: number
                min: '1'
                max: '127'
        """
        connection = I2CConnection(address, bus=bus, freq=400_000, reg_bytes=2)
        self._driver = MLX90632Full(connection)

    def read(self) -> tuple:
        """
        label:
            en: '%1 read (object °C, ambient °C)'
        """
        return self._driver.read()

    def read_object(self) -> float:
        """
        label:
            en: '%1 object temperature (°C)'
        """
        return self._driver.read_object()

    def read_ambient(self) -> float:
        """
        label:
            en: '%1 ambient temperature (°C)'
        """
        return self._driver.read_ambient()

    def read_raw(self) -> list:
        """
        label:
            en: '%1 raw RAM words'
        """
        return self._driver.read_raw()

    def new_data(self) -> bool:
        """
        label:
            en: '%1 new data?'
        """
        return self._driver.new_data()

    def clear_new_data(self):
        """
        label:
            en: '%1 clear new data'
        """
        self._driver.clear_new_data()

    def cycle_position(self) -> int:
        """
        label:
            en: '%1 cycle position'
        """
        return self._driver.cycle_position()

    def set_emissivity(self, epsilon: float):
        """
        label:
            en: '%1 set emissivity (0.1-1.0) %2'
        params:
            epsilon:
                name: epsilon
                type: float
                default: '1.0'
                field: number
                min: '0.1'
                max: '1.0'
        """
        self._driver.set_emissivity(epsilon)

    def get_emissivity(self) -> float:
        """
        label:
            en: '%1 emissivity'
        """
        return self._driver.get_emissivity()

    def set_mode(self, mode: int):
        """
        label:
            en: '%1 set mode %2 (0 halt, 1 sleep step, 2 step, 3 continuous)'
        params:
            mode:
                name: mode
                type: int
                default: '3'
                field: number
                min: '0'
                max: '3'
        """
        self._driver.set_mode(('halt', 'sleep_step', 'step', 'continuous')[mode])

    def measure_once(self) -> tuple:
        """
        label:
            en: '%1 step measurement (object °C, ambient °C)'
        """
        return self._driver.measure_once()

    def set_measurement_type(self, extended: int):
        """
        label:
            en: '%1 extended range %2 (0 medical/standard, 1 extended)'
        params:
            extended:
                name: extended
                type: int
                default: '0'
                field: number
                min: '0'
                max: '1'
        """
        self._driver.set_measurement_type(bool(extended))

    def set_refresh_rate(self, hertz: float):
        """
        label:
            en: '%1 write refresh rate to EEPROM %2 Hz (0.5-64)'
        params:
            hertz:
                name: hertz
                type: float
                default: '2'
                field: number
                min: '0.5'
                max: '64'
        """
        self._driver.set_refresh_rate(hertz, allow_eeprom_write=True)

    def get_refresh_rate(self) -> float:
        """
        label:
            en: '%1 refresh rate (Hz)'
        """
        return self._driver.get_refresh_rate()

    def product_code(self) -> int:
        """
        label:
            en: '%1 product code'
        """
        return self._driver.product_code()

    def chip_id(self) -> tuple:
        """
        label:
            en: '%1 chip ID (id0, id1, id2)'
        """
        return self._driver.chip_id()

    def soft_reset(self):
        """
        label:
            en: '%1 soft reset'
        """
        self._driver.soft_reset()

    def read_register(self, address: int) -> int:
        """
        label:
            en: '%1 read register %2'
        params:
            address:
                name: address
                type: int
                default: '12289'
                field: number
                min: '0'
                max: '65535'
        """
        return self._driver.read_register(address)

    def write_register(self, address: int, value: int):
        """
        label:
            en: '%1 write register %2 value %3'
        params:
            address:
                name: address
                type: int
                default: '12289'
                field: number
                min: '0'
                max: '65535'
            value:
                name: value
                type: int
                default: '0'
                field: number
                min: '0'
                max: '65535'
        """
        self._driver.write_register(address, value)
