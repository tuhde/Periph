"""HDC1080 — low-power digital humidity and temperature sensor (Texas Instruments).

14-bit relative humidity and temperature, selectable 14/11/8-bit humidity and
14/11-bit temperature resolution, integrated heater, battery-low flag and
manufacturer/device ID registers (no data-ready pin). 16-bit registers, MSB
first, addressed through a persistent pointer; a measurement is triggered by
a pointer write and read in a separate transaction (the read header is NACKed
until the result is ready). One fixed address 0x40. The same file is used on
MicroPython, CircuitPython and Linux.

Args:
    connection: Plain I2C connection pointing at the device (0x40).

The HDC1080 shares the HDC1008 register map and measurement sequence, so this
module reuses the HDC1008 driver and adds the ID registers.
"""

from .hdc1008 import HDC1008Minimal, _HDC10xxFull

I2C_ADDRESS = 0x40

_REG_MANUFACTURER_ID = 0xFE
_REG_DEVICE_ID = 0xFF


class HDC1080Minimal(HDC1008Minimal):
    """HDC1080 minimal interface: one call reads temperature and humidity.

    init() writes the configuration 0x1000 (14-bit T and RH, sequence mode,
    heater off). The constructor does not touch the bus.

    Args:
        connection: Plain I2C connection (0x40).
    """

    _NAME = 'HDC1080'


class HDC1080Full(_HDC10xxFull, HDC1080Minimal):
    """HDC1080 full interface: single values, resolution, heater, battery, serial ID, IDs.

    Args:
        connection: Plain I2C connection (0x40).
    """

    def _read_word(self, reg):
        self._connection.write(bytes([reg]))
        d = bytes(self._connection.read(2))
        return (d[0] << 8) | d[1]

    def manufacturer_id(self):
        """Read the manufacturer ID register (0xFE).

        Returns:
            int: 0x5449 for Texas Instruments.
        """
        return self._read_word(_REG_MANUFACTURER_ID)

    def device_id(self):
        """Read the device ID register (0xFF).

        Returns:
            int: 0x1050 for the HDC1080.
        """
        return self._read_word(_REG_DEVICE_ID)
