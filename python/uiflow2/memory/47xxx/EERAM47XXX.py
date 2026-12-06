"""
file     EERAM47XXX
time     2026-12-06
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.chips.memory._47xxx import EERAM47XXXFull


class EERAM47XXX:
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

    def __init__(self, bus: int = 0, address: int = 80, size: int = 512):
        """
        label:
            en: '%1 init bus %2 SRAM address %3 size %4'
        params:
            bus:
                name: bus
                type: int
                default: '0'
                field: number
            address:
                name: address
                type: int
                default: '80'
                field: number
            size:
                name: size
                type: int
                default: '512'
                field: number
        """
        self._driver = EERAM47XXXFull(
            I2CConnection(address, bus=bus, reg_bytes=2), size,
            I2CConnection(address - 0x38, bus=bus, reg_bytes=1))

    def read_byte(self, address: int) -> int:
        """
        label:
            en: '%1 read byte address %2'
        params:
            address:
                name: address
                type: int
                field: number
        """
        return self._driver.read_byte(address)

    def write_byte(self, address: int, value: int):
        """
        label:
            en: '%1 write byte address %2 value %3'
        params:
            address:
                name: address
                type: int
                field: number
            value:
                name: value
                type: int
                field: number
        """
        self._driver.write_byte(address, value)

    def read(self, address: int, length: int) -> str:
        """
        label:
            en: '%1 read address %2 length %3 (hex)'
        params:
            address:
                name: address
                type: int
                field: number
            length:
                name: length
                type: int
                field: number
        """
        return self._driver.read(address, length).hex()

    def write(self, address: int, data: str):
        """
        label:
            en: '%1 write address %2 data (hex) %3'
        params:
            address:
                name: address
                type: int
                field: number
            data:
                name: data
                type: str
        """
        self._driver.write(address, bytes.fromhex(data))

    def fill(self, address: int, length: int, value: int = 0):
        """
        label:
            en: '%1 fill address %2 length %3 value %4'
        params:
            address:
                name: address
                type: int
                field: number
            length:
                name: length
                type: int
                field: number
            value:
                name: value
                type: int
                default: '0'
                field: number
        """
        self._driver.fill(address, length, value)

    def size(self) -> int:
        """
        label:
            en: '%1 size (bytes)'
        """
        return self._driver.size()

    def read_status(self) -> int:
        """
        label:
            en: '%1 STATUS register'
        """
        return self._driver.read_status()

    def array_modified(self) -> bool:
        """
        label:
            en: '%1 array modified (AM)'
        """
        return self._driver.array_modified()

    def auto_store_enabled(self) -> bool:
        """
        label:
            en: '%1 Auto-Store enabled (ASE)'
        """
        return self._driver.auto_store_enabled()

    def set_auto_store(self, enable: int = 1):
        """
        label:
            en: '%1 set Auto-Store enable %2 (1 = on, 0 = off)'
        params:
            enable:
                name: enable
                type: int
                default: '1'
                field: number
        """
        self._driver.set_auto_store(bool(enable))

    def event(self) -> bool:
        """
        label:
            en: '%1 event flag (EVENT)'
        """
        return self._driver.event()

    def clear_event(self):
        """
        label:
            en: '%1 clear event flag'
        """
        self._driver.clear_event()

    def block_protect(self) -> int:
        """
        label:
            en: '%1 block protect (BP 0-7)'
        """
        return self._driver.block_protect()

    def set_block_protect(self, bp: int):
        """
        label:
            en: '%1 set block protect %2 (0-7)'
        params:
            bp:
                name: bp
                type: int
                field: number
        """
        self._driver.set_block_protect(bp)

    def store(self):
        """
        label:
            en: '%1 software Store'
        """
        self._driver.store()

    def recall(self):
        """
        label:
            en: '%1 software Recall'
        """
        self._driver.recall()
