"""MLX90614 — infra-red thermometer (Melexis).

Factory-calibrated IR thermopile and signal-conditioning ASSP in a TO-39
can. Measures the object temperature (−70…+380 °C) and the ambient (die)
temperature (−40…+125 °C) with 0.02 °C resolution over an SMBus-compatible
interface (10–100 kHz). Emissivity, FIR/IIR filters, gain, the slave address
and the PWM temperature range live in EEPROM. The same driver file is used on
MicroPython, CircuitPython, and Linux hosts.

Every transfer is an SMBus word with a PEC (CRC-8, polynomial 0x07):
read = ``[SA+W][cmd][Sr][SA+R][LSB][MSB][PEC]``, write =
``[SA+W][cmd][LSB][MSB][PEC]``. The driver computes and verifies the PEC
itself, so it needs the 7-bit slave address the connection is bound to.

Args:
    connection: RegisterConnection (I²C, ``reg_bytes`` = 1) bound to the
        device, clocked at 100 kHz or less.
    address: 7-bit slave address the connection uses (default 0x5A).
"""

import time

I2C_ADDRESS = 0x5A

# Command codes.
_CMD_RAM = 0x00
_CMD_EEPROM = 0x20
_CMD_FLAGS = 0xF0
_CMD_SLEEP = 0xFF

# RAM words.
_RAM_RAW_IR1 = 0x04
_RAM_RAW_IR2 = 0x05
_RAM_TA = 0x06
_RAM_TOBJ1 = 0x07
_RAM_TOBJ2 = 0x08

# EEPROM words.
_EE_TOMAX = 0x00
_EE_TOMIN = 0x01
_EE_EMISSIVITY = 0x04
_EE_CONFIG1 = 0x05
_EE_ADDRESS = 0x0E
_EE_ID = 0x1C
_EE_PROTECTED = (0x0F, 0x19, 0x1C, 0x1D, 0x1E, 0x1F)

_CONFIG_DUAL = 0x0040
_FIR_CODES = {128: 4, 256: 5, 512: 6, 1024: 7}

_EEPROM_WAIT_S = 0.01
_WAKE_LOW_S = 0.04
_WAKE_VALID_S = 0.25


def _crc8(data):
    """SMBus PEC: CRC-8, polynomial x^8 + x^2 + x + 1, init 0."""
    crc = 0
    for byte in data:
        crc ^= byte
        for _ in range(8):
            crc = ((crc << 1) ^ 0x07) if crc & 0x80 else (crc << 1)
        crc &= 0xFF
    return crc


def _to_celsius(word):
    return word * 0.02 - 273.15


class MLX90614Minimal:
    """MLX90614 IR thermometer — minimal interface.

    Reads the object temperature of IR zone 1. Construction stores the
    connection only; no bus access. The first valid result is available
    250 ms after power-on.

    Default configuration (factory EEPROM, not written):
        - emissivity 1.0
        - FIR/IIR filters and gain as programmed by Melexis
        - SMBus output mode

    Args:
        connection: RegisterConnection (I²C, ``reg_bytes`` = 1) bound to the
            device, clocked at 100 kHz or less.
        address: 7-bit slave address the connection uses (default 0x5A);
            needed for the PEC.
    """

    def __init__(self, connection, address=I2C_ADDRESS):
        self._connection = connection
        self._address = address & 0x7F

    def _read_word(self, command):
        data = self._connection.read_reg(command, 3)
        sa_w = self._address << 1
        pec = _crc8(bytes([sa_w, command, sa_w | 1, data[0], data[1]]))
        if pec != data[2] and not (
                command == _CMD_FLAGS
                and _crc8(bytes([sa_w | 1, command, data[0], data[1]])) == data[2]):
            raise OSError('MLX90614 PEC mismatch')
        return data[0] | (data[1] << 8)

    def _write_word(self, command, value):
        lsb = value & 0xFF
        msb = (value >> 8) & 0xFF
        pec = _crc8(bytes([self._address << 1, command, lsb, msb]))
        self._connection.write_reg(command, bytes([lsb, msb, pec]))

    def _read_temperature(self, ram):
        word = self._read_word(_CMD_RAM | ram)
        if word & 0x8000:
            raise OSError('MLX90614 temperature error flag set')
        return _to_celsius(word)

    def read_object_temperature(self):
        """Read the object temperature of IR zone 1 (``TOBJ1``).

        Returns:
            float: Object temperature in °C (0.02 °C resolution).

        Raises:
            OSError: On a PEC mismatch or when the error flag (bit 15) is set.
        """
        return self._read_temperature(_RAM_TOBJ1)


class MLX90614Full(MLX90614Minimal):
    """MLX90614 full interface — extends Minimal with ambient and second-zone
    temperatures, raw IR data, RAM/EEPROM access, emissivity, filters, gain,
    slave address, PWM range, flags, device ID, sleep and wake.

    EEPROM changes (emissivity, filters, gain, address, range) take effect
    after the next power cycle.

    Args:
        connection: RegisterConnection (I²C, ``reg_bytes`` = 1) bound to the
            device, clocked at 100 kHz or less.
        address: 7-bit slave address the connection uses (default 0x5A).
        wake_pin: Optional OutputPin wired to SDA; ``wake()`` pulls it low
            for 40 ms to leave sleep mode.
    """

    IIR_50 = 0
    IIR_25 = 1
    IIR_17 = 2
    IIR_13 = 3
    IIR_100 = 4
    IIR_80 = 5
    IIR_67 = 6
    IIR_57 = 7

    FLAG_EEBUSY = 0x80
    FLAG_EE_DEAD = 0x20
    FLAG_INIT = 0x10

    def __init__(self, connection, address=I2C_ADDRESS, wake_pin=None):
        super().__init__(connection, address)
        self._wake_pin = wake_pin

    def read_ambient_temperature(self):
        """Read the ambient (die) temperature (``TA``).

        Returns:
            float: Ambient temperature in °C.

        Raises:
            OSError: On a PEC mismatch or when the error flag is set.
        """
        return self._read_temperature(_RAM_TA)

    def read_object2_temperature(self):
        """Read the object temperature of IR zone 2 (``TOBJ2``, dual-zone parts).

        Returns:
            float: Object temperature in °C.

        Raises:
            OSError: If the part is single-zone (CONFIG1 bit 6 clear), on a
                PEC mismatch or when the error flag is set.
        """
        if not self.get_config() & _CONFIG_DUAL:
            raise OSError('MLX90614 is a single-zone part')
        return self._read_temperature(_RAM_TOBJ2)

    def read_raw_ir(self, channel):
        """Read the raw data of an IR channel.

        Args:
            channel: 1 or 2.

        Returns:
            int: Signed raw IR value (sign-magnitude decoded).

        Raises:
            ValueError: If channel is not 1 or 2.
        """
        if channel not in (1, 2):
            raise ValueError('channel must be 1 or 2')
        word = self._read_word(_CMD_RAM | (_RAM_RAW_IR1 if channel == 1 else _RAM_RAW_IR2))
        return -(word & 0x7FFF) if word & 0x8000 else word

    def read_ram(self, address):
        """Read one 16-bit RAM word.

        Args:
            address: RAM address, 0x00–0x1F.

        Returns:
            int: Word value, 0–65535.

        Raises:
            ValueError: If address is outside 0x00–0x1F.
        """
        if not 0 <= address <= 0x1F:
            raise ValueError('address must be 0x00..0x1F')
        return self._read_word(_CMD_RAM | address)

    def read_eeprom(self, address):
        """Read one 16-bit EEPROM word.

        Args:
            address: EEPROM address, 0x00–0x1F.

        Returns:
            int: Word value, 0–65535.

        Raises:
            ValueError: If address is outside 0x00–0x1F.
        """
        if not 0 <= address <= 0x1F:
            raise ValueError('address must be 0x00..0x1F')
        return self._read_word(_CMD_EEPROM | address)

    def write_eeprom(self, address, value):
        """Write one EEPROM word: erase, wait, verify, write, wait, verify.

        The change takes effect after the next power cycle.

        Args:
            address: EEPROM address, 0x00–0x1F, except 0x0F, 0x19 (factory
                calibration) and 0x1C–0x1F (device ID).
            value: Word value, 0–65535.

        Raises:
            ValueError: If address is out of range or protected, or value is
                out of range.
            OSError: If the read-back after erase or write does not match.
        """
        if not 0 <= address <= 0x1F or address in _EE_PROTECTED:
            raise ValueError('EEPROM address not writable')
        if not 0 <= value <= 0xFFFF:
            raise ValueError('value must be 0..65535')
        command = _CMD_EEPROM | address
        self._write_word(command, 0x0000)
        time.sleep(_EEPROM_WAIT_S)
        if self._read_word(command) != 0x0000:
            raise OSError('MLX90614 EEPROM erase failed')
        self._write_word(command, value)
        time.sleep(_EEPROM_WAIT_S)
        if self._read_word(command) != value:
            raise OSError('MLX90614 EEPROM write failed')

    def get_emissivity(self):
        """Read the emissivity from EEPROM.

        Returns:
            float: Emissivity, 0.0–1.0.
        """
        return self.read_eeprom(_EE_EMISSIVITY) / 65535

    def set_emissivity(self, epsilon):
        """Write the emissivity to EEPROM (``round(65535 × ε)``).

        Args:
            epsilon: Emissivity, 0.1–1.0.

        Raises:
            ValueError: If epsilon is outside 0.1–1.0.
        """
        if not 0.1 <= epsilon <= 1.0:
            raise ValueError('epsilon must be 0.1..1.0')
        self.write_eeprom(_EE_EMISSIVITY, int(round(65535 * epsilon)))

    def get_config(self):
        """Read CONFIG1 (EEPROM 0x05).

        Returns:
            int: CONFIG1 word.
        """
        return self.read_eeprom(_EE_CONFIG1)

    def set_filters(self, fir, iir):
        """Set the FIR and IIR filters; only CONFIG1 bits 10:8 and 2:0 change.

        Args:
            fir: FIR length, 128, 256, 512 or 1024.
            iir: IIR code 0–7 (see the ``IIR_*`` constants).

        Raises:
            ValueError: If fir or iir is out of range.
        """
        if fir not in _FIR_CODES:
            raise ValueError('fir must be 128, 256, 512 or 1024')
        if not 0 <= iir <= 7:
            raise ValueError('iir must be 0..7')
        config = self.get_config()
        self.write_eeprom(_EE_CONFIG1, (config & ~0x0707 & 0xFFFF) | (_FIR_CODES[fir] << 8) | iir)

    def set_gain(self, code):
        """Set the amplifier gain; only CONFIG1 bits 13:11 change.

        Args:
            code: Gain code 0–7 (1, 3, 6, 12.5, 25, 50, 100, 100).

        Raises:
            ValueError: If code is outside 0–7.
        """
        if not 0 <= code <= 7:
            raise ValueError('code must be 0..7')
        config = self.get_config()
        self.write_eeprom(_EE_CONFIG1, (config & ~0x3800 & 0xFFFF) | (code << 11))

    def get_address(self):
        """Read the SMBus slave address from EEPROM 0x0E.

        Returns:
            int: 7-bit address.
        """
        return self.read_eeprom(_EE_ADDRESS) & 0x7F

    def set_address(self, address):
        """Write a new SMBus slave address to EEPROM 0x0E.

        The MSB of the word is kept. The new address is used after the next
        power cycle; this driver keeps talking to the current one.

        Args:
            address: 7-bit address, 0x01–0x7F.

        Raises:
            ValueError: If address is outside 0x01–0x7F.
        """
        if not 0x01 <= address <= 0x7F:
            raise ValueError('address must be 0x01..0x7F')
        word = self.read_eeprom(_EE_ADDRESS)
        self.write_eeprom(_EE_ADDRESS, (word & 0xFF00) | address)

    def get_range(self):
        """Read the object temperature range TOMIN/TOMAX (PWM scaling).

        Returns:
            tuple: (to_min_c, to_max_c) in °C.
        """
        return (self.read_eeprom(_EE_TOMIN) / 100 - 273.15,
                self.read_eeprom(_EE_TOMAX) / 100 - 273.15)

    def set_range(self, to_min_c, to_max_c):
        """Write the object temperature range TOMIN/TOMAX (``100 × (T + 273.15)``).

        Args:
            to_min_c: Lower limit in °C.
            to_max_c: Upper limit in °C.

        Raises:
            ValueError: If a limit is outside −273.15…+382.2 °C or
                to_min_c > to_max_c.
        """
        lo = int(round((to_min_c + 273.15) * 100))
        hi = int(round((to_max_c + 273.15) * 100))
        if not 0 <= lo <= hi <= 0xFFFF:
            raise ValueError('invalid temperature range')
        self.write_eeprom(_EE_TOMIN, lo)
        self.write_eeprom(_EE_TOMAX, hi)

    def read_flags(self):
        """Read the flags word (command 0xF0).

        Returns:
            int: Flags; ``FLAG_EEBUSY`` (bit 7), ``FLAG_EE_DEAD`` (bit 5),
            ``FLAG_INIT`` (bit 4).
        """
        return self._read_word(_CMD_FLAGS)

    def read_id(self):
        """Read the 64-bit device ID from EEPROM 0x1C–0x1F.

        Returns:
            int: ID, ID_0 in the lowest 16 bits.
        """
        value = 0
        for i in range(4):
            value |= self.read_eeprom(_EE_ID + i) << (16 * i)
        return value

    def sleep(self):
        """Enter sleep mode (command 0xFF with PEC, ≈ 2.5 µA).

        Only a wake-up request on SDA (``wake()``) or a power cycle brings
        the chip back.
        """
        pec = _crc8(bytes([self._address << 1, _CMD_SLEEP]))
        self._connection.write(bytes([_CMD_SLEEP, pec]))

    def wake(self):
        """Leave sleep mode: pull SDA low for 40 ms through ``wake_pin``.

        Waits 250 ms afterwards until the first data are valid.

        Raises:
            OSError: If no wake_pin was given.
        """
        if self._wake_pin is None:
            raise OSError('MLX90614 wake needs a wake_pin (or a power cycle)')
        self._wake_pin.set(False)
        time.sleep(_WAKE_LOW_S)
        self._wake_pin.set(True)
        time.sleep(_WAKE_VALID_S)
