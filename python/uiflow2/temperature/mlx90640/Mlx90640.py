"""
file     Mlx90640
time     2026-12-04
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.chips.temperature.mlx90640 import MLX90640Full


class Mlx90640:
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

    def __init__(self, bus: int = 0, address: int = 51):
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
                default: '51'
                field: number
                min: '1'
                max: '127'
        """
        connection = I2CConnection(address, bus=bus, freq=400_000, reg_bytes=2)
        self._driver = MLX90640Full(connection)

    def read_frame(self) -> list:
        """
        label:
            en: '{label}'
        """
        return self._driver.read_frame()

    def read_ambient(self) -> float:
        """
        label:
            en: '{label}'
        """
        return self._driver.read_ambient()

    def read_subpage(self) -> tuple:
        """
        label:
            en: '{label}'
        """
        return self._driver.read_subpage()

    def read_pixel(self, row: int, column: int) -> float:
        """
        label:
            en: '{label}'
        params:
            row:
                name: row
                type: int
                default: '12'
                field: number
                min: '0'
                max: '23'
            column:
                name: column
                type: int
                default: '16'
                field: number
                min: '0'
                max: '31'
        """
        return self._driver.read_pixel(row, column)

    def read_raw(self) -> list:
        """
        label:
            en: '{label}'
        """
        return self._driver.read_raw()

    def data_ready(self) -> bool:
        """
        label:
            en: '{label}'
        """
        return self._driver.data_ready()

    def clear_data_ready(self):
        """
        label:
            en: '{label}'
        """
        self._driver.clear_data_ready()

    def set_refresh_rate(self, hertz: float):
        """
        label:
            en: '{label}'
        params:
            hertz:
                name: hertz
                type: float
                default: '2'
                field: number
                min: '0.5'
                max: '64'
        """
        self._driver.set_refresh_rate(hertz)

    def get_refresh_rate(self) -> float:
        """
        label:
            en: '{label}'
        """
        return self._driver.get_refresh_rate()

    def set_resolution(self, bits: int):
        """
        label:
            en: '{label}'
        params:
            bits:
                name: bits
                type: int
                default: '18'
                field: number
                min: '16'
                max: '19'
        """
        self._driver.set_resolution(bits)

    def get_resolution(self) -> int:
        """
        label:
            en: '{label}'
        """
        return self._driver.get_resolution()

    def set_chess_mode(self, chess: int):
        """
        label:
            en: '{label}'
        params:
            chess:
                name: chess
                type: int
                default: '1'
                field: number
                min: '0'
                max: '1'
        """
        self._driver.set_chess_mode(bool(chess))

    def set_subpage_mode(self, mode: int):
        """
        label:
            en: '{label}'
        params:
            mode:
                name: mode
                type: int
                default: '0'
                field: number
                min: '0'
                max: '2'
        """
        self._driver.set_subpage_mode(('alternate', 'subpage0', 'subpage1')[mode])

    def set_emissivity(self, epsilon: float):
        """
        label:
            en: '{label}'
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
            en: '{label}'
        """
        return self._driver.get_emissivity()

    def set_reflected_temperature(self, auto: int, celsius: float):
        """
        label:
            en: '{label}'
        params:
            auto:
                name: auto
                type: int
                default: '1'
                field: number
                min: '0'
                max: '1'
            celsius:
                name: celsius
                type: float
                default: '20'
                field: number
                min: '-40'
                max: '300'
        """
        self._driver.set_reflected_temperature(None if auto else celsius)

    def step_measurement(self):
        """
        label:
            en: '{label}'
        """
        self._driver.step_measurement()

    def bad_pixels(self) -> list:
        """
        label:
            en: '{label}'
        """
        return self._driver.bad_pixels()

    def correct_bad_pixels(self, on: int):
        """
        label:
            en: '{label}'
        params:
            on:
                name: on
                type: int
                default: '0'
                field: number
                min: '0'
                max: '1'
        """
        self._driver.correct_bad_pixels(bool(on))

    def set_i2c_address(self, address: int):
        """
        label:
            en: '{label}'
        params:
            address:
                name: address
                type: int
                default: '51'
                field: number
                min: '1'
                max: '127'
        """
        self._driver.set_i2c_address(address, allow_eeprom_write=True)

    def read_register(self, address: int) -> int:
        """
        label:
            en: '{label}'
        params:
            address:
                name: address
                type: int
                default: '32781'
                field: number
                min: '0'
                max: '65535'
        """
        return self._driver.read_register(address)

    def write_register(self, address: int, value: int):
        """
        label:
            en: '{label}'
        params:
            address:
                name: address
                type: int
                default: '32781'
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
