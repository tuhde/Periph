"""
file     MLX90614
time     2026-12-03
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.chips.temperature.mlx90614 import MLX90614Full


class MLX90614:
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

    def __init__(self, bus: int = 0, address: int = 90):
        """
        label:
            en: '%1 init bus %2 address (default 90) %3'
        params:
            bus:
                name: bus
                type: int
                default: '0'
                field: number
            address:
                name: address
                type: int
                default: '90'
                field: number
                min: '1'
                max: '127'
        """
        connection = I2CConnection(address, bus=bus, freq=100_000)
        self._driver = MLX90614Full(connection, address)

    def read_object_temperature(self) -> float:
        """
        label:
            en: '%1 object temperature (°C)'
        """
        return self._driver.read_object_temperature()

    def read_ambient_temperature(self) -> float:
        """
        label:
            en: '%1 ambient temperature (°C)'
        """
        return self._driver.read_ambient_temperature()

    def read_object2_temperature(self) -> float:
        """
        label:
            en: '%1 object 2 temperature (°C)'
        """
        return self._driver.read_object2_temperature()

    def read_raw_ir(self, channel: int) -> int:
        """
        label:
            en: '%1 raw IR channel (1-2) %2'
        params:
            channel:
                name: channel
                type: int
                default: '1'
                field: number
                min: '1'
                max: '2'
        """
        return self._driver.read_raw_ir(channel)

    def read_ram(self, address: int) -> int:
        """
        label:
            en: '%1 read RAM word (0-31) %2'
        params:
            address:
                name: address
                type: int
                default: '6'
                field: number
                min: '0'
                max: '31'
        """
        return self._driver.read_ram(address)

    def read_eeprom(self, address: int) -> int:
        """
        label:
            en: '%1 read EEPROM word (0-31) %2'
        params:
            address:
                name: address
                type: int
                default: '5'
                field: number
                min: '0'
                max: '31'
        """
        return self._driver.read_eeprom(address)

    def write_eeprom(self, address: int, value: int):
        """
        label:
            en: '%1 write EEPROM address %2 value %3'
        params:
            address:
                name: address
                type: int
                default: '4'
                field: number
                min: '0'
                max: '31'
            value:
                name: value
                type: int
                default: '65535'
                field: number
                min: '0'
                max: '65535'
        """
        self._driver.write_eeprom(address, value)

    def get_emissivity(self) -> float:
        """
        label:
            en: '%1 emissivity'
        """
        return self._driver.get_emissivity()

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
        """
        self._driver.set_emissivity(epsilon)

    def get_config(self) -> int:
        """
        label:
            en: '%1 CONFIG1 register'
        """
        return self._driver.get_config()

    def set_filters(self, fir: int, iir: int):
        """
        label:
            en: '%1 set filters FIR (128/256/512/1024) %2 IIR code (0-7) %3'
        params:
            fir:
                name: fir
                type: int
                default: '1024'
                field: number
                min: '128'
                max: '1024'
            iir:
                name: iir
                type: int
                default: '4'
                field: number
                min: '0'
                max: '7'
        """
        self._driver.set_filters(fir, iir)

    def set_gain(self, code: int):
        """
        label:
            en: '%1 set gain code (0-7) %2'
        params:
            code:
                name: code
                type: int
                default: '0'
                field: number
                min: '0'
                max: '7'
        """
        self._driver.set_gain(code)

    def get_address(self) -> int:
        """
        label:
            en: '%1 slave address'
        """
        return self._driver.get_address()

    def set_address(self, address: int):
        """
        label:
            en: '%1 set slave address (1-127) %2'
        params:
            address:
                name: address
                type: int
                default: '90'
                field: number
                min: '1'
                max: '127'
        """
        self._driver.set_address(address)

    def set_range(self, to_min_c: float, to_max_c: float):
        """
        label:
            en: '%1 set PWM range min (°C) %2 max (°C) %3'
        params:
            to_min_c:
                name: to_min_c
                type: float
                default: '0.0'
                field: number
            to_max_c:
                name: to_max_c
                type: float
                default: '50.0'
                field: number
        """
        self._driver.set_range(to_min_c, to_max_c)

    def read_flags(self) -> int:
        """
        label:
            en: '%1 flags'
        """
        return self._driver.read_flags()

    def read_id(self) -> int:
        """
        label:
            en: '%1 device ID'
        """
        return self._driver.read_id()

    def sleep(self):
        """
        label:
            en: '%1 sleep'
        """
        self._driver.sleep()
