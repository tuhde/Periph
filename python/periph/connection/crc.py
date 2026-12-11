"""Shared CRC routines used by chip drivers and connections.

All functions take an iterable of ints (bytes, bytearray or a list) and return
the CRC as an int. The same file is used on MicroPython, CircuitPython and
Linux hosts.

- crc8(): CRC-8, MSB first, no reflection, no final XOR. Defaults to the
  Sensirion CRC (polynomial 0x31, init 0xFF); init 0x00 is the Si7021 / HTU21D-F
  / HTU31D variant.
- crc8_smbus(): SMBus PEC / CRC-8-ATM (polynomial 0x07, init 0x00).
- crc8_tmc(): the Trinamic UART datagram CRC (polynomial 0x07, init 0x00, each
  byte fed LSB first).
- crc16_modbus(): CRC-16/MODBUS (reflected polynomial 0xA001, init 0xFFFF).
"""


def crc8(data, polynomial=0x31, init=0xFF):
    """CRC-8, MSB first, no reflection, no final XOR.

    Args:
        data: Bytes to check.
        polynomial: Generator polynomial without the x^8 term (default 0x31).
        init: Initial value (default 0xFF, the Sensirion CRC).

    Returns:
        int: The CRC (``crc8(b'\\xBE\\xEF') == 0x92``).
    """
    crc = init
    for b in data:
        crc ^= b
        for _ in range(8):
            crc = ((crc << 1) ^ polynomial) & 0xFF if crc & 0x80 else (crc << 1) & 0xFF
    return crc


def crc8_smbus(data):
    """SMBus PEC: CRC-8 with polynomial 0x07 (x^8 + x^2 + x + 1), init 0x00.

    Args:
        data: Bytes to check.

    Returns:
        int: The PEC byte.
    """
    return crc8(data, 0x07, 0x00)


def crc8_tmc(data):
    """Trinamic UART CRC-8: polynomial 0x07, init 0x00, each byte fed LSB first.

    Args:
        data: Datagram bytes without the CRC.

    Returns:
        int: The CRC byte.
    """
    crc = 0
    for byte in data:
        for _ in range(8):
            if (crc >> 7) ^ (byte & 1):
                crc = ((crc << 1) ^ 0x07) & 0xFF
            else:
                crc = (crc << 1) & 0xFF
            byte >>= 1
    return crc


def crc16_modbus(data):
    """CRC-16/MODBUS: reflected polynomial 0xA001, init 0xFFFF, no final XOR.

    Args:
        data: Bytes to check.

    Returns:
        int: The 16-bit CRC (transmitted low byte first).
    """
    crc = 0xFFFF
    for byte in data:
        crc ^= byte
        for _ in range(8):
            crc = (crc >> 1) ^ 0xA001 if crc & 1 else crc >> 1
    return crc
