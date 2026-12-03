"""SPS30 laser particulate matter sensor (Sensirion) — I²C driver.

The SPS30 speaks a pointer protocol over I²C (fixed address ``0x69``, SEL pin
tied to GND before power-up): a 16-bit pointer address is written MSB first
("set pointer"), optionally followed by data words each with a CRC-8
(polynomial ``0x31``, init ``0xFF``); a read returns 16-bit words, each
followed by a CRC-8. The pointer itself carries no CRC. There is no register
file, so the driver uses a plain ``Connection``.

In measurement mode the module delivers one new sample per second: the mass
concentrations PM1.0, PM2.5, PM4.0 and PM10 in µg/m³, the cumulative number
concentrations PM0.5 … PM10 in 1/cm³ and the typical particle size in µm,
each as a big-endian IEEE-754 float.
"""

import struct
import time


def _delay_ms(ms):
    """Sleep for ``ms`` milliseconds."""
    if ms <= 0:
        return
    if hasattr(time, 'sleep_ms'):
        time.sleep_ms(int(ms))
    else:
        time.sleep(ms / 1000.0)


def crc8(data):
    """Sensirion CRC-8 (polynomial 0x31, init 0xFF, no reflection, no final XOR).

    Args:
        data: Bytes to check (normally one 16-bit word).

    Returns:
        int: The CRC (``crc8(b'\\xBE\\xEF') == 0x92``).
    """
    crc = 0xFF
    for b in data:
        crc ^= b
        for _ in range(8):
            crc = ((crc << 1) ^ 0x31) & 0xFF if crc & 0x80 else (crc << 1) & 0xFF
    return crc


class SPS30Error(OSError):
    """SPS30 error: a CRC mismatch, a short read or a data-ready timeout."""


class SPS30Minimal:
    """SPS30 particulate matter sensor — minimal interface.

    Construction reads the article code (presence check) and starts the
    measurement (the fan starts; first valid values after < 8 s). ``read()``
    waits for the next sample and returns the four mass concentrations.

    Default configuration:
        - measurement mode on (``0x0010`` with argument ``0x0300``)
        - auto-cleaning interval left at the stored value (default 7 days, not rewritten)

    Args:
        connection: Plain I²C ``Connection`` bound to address 0x69.

    Raises:
        SPS30Error: If the article code read fails its CRC check.
    """

    ADDRESS = 0x69

    PTR_START_MEASUREMENT = 0x0010
    PTR_STOP_MEASUREMENT = 0x0104
    PTR_READ_DATA_READY = 0x0202
    PTR_READ_MEASURED_VALUES = 0x0300
    PTR_AUTO_CLEANING_INTERVAL = 0x8004
    PTR_START_FAN_CLEANING = 0x5607
    PTR_ARTICLE_CODE = 0xD025
    PTR_SERIAL_NUMBER = 0xD033
    PTR_RESET = 0xD304

    _MEASUREMENT_MODE = 0x0300           # data bytes 0x03 (mode), 0x00 (dummy)
    _COMMAND_MS = 20
    _RESET_MS = 100
    _FAN_CLEANING_MS = 10000
    _POLL_MS = 100
    _POLL_COUNT = 40                     # 1 s sampling interval + 3 s margin
    _STRING_BYTES = 48                   # 32 characters, 2 per word + CRC

    _MASS_KEYS = ('pm1_0', 'pm2_5', 'pm4_0', 'pm10')
    _NUMBER_KEYS = ('nc0_5', 'nc1_0', 'nc2_5', 'nc4_0', 'nc10')
    _ALL_KEYS = _MASS_KEYS + _NUMBER_KEYS + ('typical_size_um',)

    def __init__(self, connection):
        self._connection = connection
        self._read_string(self.PTR_ARTICLE_CODE)
        self._command(self.PTR_START_MEASUREMENT, (self._MEASUREMENT_MODE,))

    # --- protocol -----------------------------------------------------------------

    def _write_pointer(self, pointer, words=()):
        """Set the pointer, optionally followed by data words with CRCs."""
        data = bytearray([(pointer >> 8) & 0xFF, pointer & 0xFF])
        for w in words:
            pair = bytes([(w >> 8) & 0xFF, w & 0xFF])
            data += pair + bytes([crc8(pair)])
        self._connection.write(bytes(data))

    def _command(self, pointer, words=()):
        """Write a command (pointer + data words) and wait the 20 ms execution time."""
        self._write_pointer(pointer, words)
        _delay_ms(self._COMMAND_MS)

    def _read_bytes(self, pointer, count):
        """Set the pointer and read ``count`` CRC-checked words; return their data bytes."""
        self._write_pointer(pointer)
        data = bytes(self._connection.read(3 * count))
        if len(data) != 3 * count:
            raise SPS30Error('SPS30 short read')
        out = bytearray()
        for i in range(count):
            chunk = data[3 * i:3 * i + 2]
            if crc8(chunk) != data[3 * i + 2]:
                raise SPS30Error('SPS30 CRC mismatch')
            out += chunk
        return bytes(out)

    def _read_string(self, pointer):
        """Read a zero-terminated ASCII string (up to 32 characters)."""
        raw = self._read_bytes(pointer, self._STRING_BYTES // 3)
        end = raw.find(b'\x00')
        if end >= 0:
            raw = raw[:end]
        return raw.decode('ascii')

    def _is_ready(self):
        return self._read_bytes(self.PTR_READ_DATA_READY, 1)[1] == 0x01

    def _wait_ready(self):
        """Poll the data-ready flag every 100 ms, for up to 4 s."""
        for i in range(self._POLL_COUNT):
            if self._is_ready():
                return
            _delay_ms(self._POLL_MS)
        raise SPS30Error('SPS30 data-ready timeout (is the measurement started?)')

    def _read_values(self):
        """Wait for a new sample, read ``0x0300`` (60 bytes) and convert the ten floats."""
        self._wait_ready()
        raw = self._read_bytes(self.PTR_READ_MEASURED_VALUES, 20)
        values = struct.unpack('>10f', raw)
        result = {}
        for i in range(10):
            result[self._ALL_KEYS[i]] = values[i]
        return result

    # --- Minimal API --------------------------------------------------------------

    def read(self):
        """Wait for the next sample and return the mass concentrations.

        Polls the data-ready flag (``0x0202``) every 100 ms for up to 4 s
        (the 1 s sampling interval plus 3 s), then reads ``0x0300``
        (60 bytes, 20 CRCs) and converts the floats.

        Returns:
            dict: ``{pm1_0, pm2_5, pm4_0, pm10}`` in µg/m³.

        Raises:
            SPS30Error: On a CRC mismatch, a short read or a data-ready timeout.
        """
        v = self._read_values()
        return {'pm1_0': v['pm1_0'], 'pm2_5': v['pm2_5'], 'pm4_0': v['pm4_0'], 'pm10': v['pm10']}


class SPS30Full(SPS30Minimal):
    """SPS30 full interface — all values, start/stop, fan cleaning, identity and raw access.

    Extends SPS30Minimal with all ten measured values, the data-ready flag,
    start/stop of the measurement, the auto-cleaning interval, manual fan
    cleaning, article code, serial number, reset and raw pointer access.

    Args:
        connection: Plain I²C ``Connection`` bound to address 0x69.
    """

    # --- measurement ----------------------------------------------------------

    def read_all(self):
        """Wait for the next sample and return all ten values.

        Returns:
            dict: ``pm1_0``, ``pm2_5``, ``pm4_0``, ``pm10`` (µg/m³), ``nc0_5``,
            ``nc1_0``, ``nc2_5``, ``nc4_0``, ``nc10`` (1/cm³, cumulative bins
            from 0.3 µm) and ``typical_size_um`` (µm).

        Raises:
            SPS30Error: On a CRC mismatch, a short read or a data-ready timeout.
        """
        return self._read_values()

    def read_number_concentration(self):
        """Wait for the next sample and return the five number-concentration bins.

        Returns:
            dict: ``nc0_5``, ``nc1_0``, ``nc2_5``, ``nc4_0``, ``nc10`` in 1/cm³.

        Raises:
            SPS30Error: On a CRC mismatch, a short read or a data-ready timeout.
        """
        v = self._read_values()
        result = {}
        for k in self._NUMBER_KEYS:
            result[k] = v[k]
        return result

    def data_ready(self):
        """Read the data-ready flag (``0x0202``).

        Returns:
            bool: True if a new measurement is ready.
        """
        return self._is_ready()

    def start(self):
        """Start the measurement (``0x0010``, argument ``0x03 0x00``); the fan starts."""
        self._command(self.PTR_START_MEASUREMENT, (self._MEASUREMENT_MODE,))

    def stop(self):
        """Stop the measurement (``0x0104``); the module returns to Idle mode."""
        self._command(self.PTR_STOP_MEASUREMENT)

    # --- fan cleaning ---------------------------------------------------------

    def set_cleaning_interval(self, seconds):
        """Write the auto-cleaning interval (``0x8004``).

        The value is stored permanently in non-volatile memory — call rarely.
        A read returns the old value until the next start or reset.

        Args:
            seconds: Interval in seconds (0–4294967295); 0 disables auto cleaning.

        Raises:
            ValueError: If seconds is out of range.
        """
        if not 0 <= seconds <= 0xFFFFFFFF:
            raise ValueError('seconds must be 0..4294967295')
        self._command(self.PTR_AUTO_CLEANING_INTERVAL, ((seconds >> 16) & 0xFFFF, seconds & 0xFFFF))

    def get_cleaning_interval(self):
        """Read the auto-cleaning interval (``0x8004``).

        Returns:
            int: Interval in seconds (0 = disabled; default 604800).
        """
        b = self._read_bytes(self.PTR_AUTO_CLEANING_INTERVAL, 2)
        return (b[0] << 24) | (b[1] << 16) | (b[2] << 8) | b[3]

    def start_fan_cleaning(self):
        """Start a manual fan cleaning (``0x5607``) and wait 10 s.

        Only valid in measurement mode; the values are not updated while the
        fan runs at maximum speed.
        """
        self._write_pointer(self.PTR_START_FAN_CLEANING)
        _delay_ms(self._FAN_CLEANING_MS)

    # --- identity -------------------------------------------------------------

    def article_code(self):
        """Read the article code (``0xD025``).

        Returns:
            str: Up to 32 ASCII characters.
        """
        return self._read_string(self.PTR_ARTICLE_CODE)

    def serial_number(self):
        """Read the serial number (``0xD033``).

        Returns:
            str: Up to 32 ASCII characters.
        """
        return self._read_string(self.PTR_SERIAL_NUMBER)

    def reset(self):
        """Software reset (``0xD304``); waits 100 ms and leaves the module in Idle mode."""
        self._write_pointer(self.PTR_RESET)
        _delay_ms(self._RESET_MS)

    # --- raw access -----------------------------------------------------------

    def read_word(self, pointer):
        """Raw read: set a 16-bit pointer and read one CRC-checked word.

        Args:
            pointer: 16-bit pointer address.

        Returns:
            bytes: The two data bytes (CRC removed).

        Raises:
            ValueError: If pointer is not 0–0xFFFF.
            SPS30Error: On a CRC mismatch.
        """
        if not 0 <= pointer <= 0xFFFF:
            raise ValueError('pointer must be 0..0xFFFF')
        return self._read_bytes(pointer, 1)

    def write_command(self, pointer, data=b''):
        """Raw write: a 16-bit pointer followed by data words with CRCs.

        ``data`` holds the data words MSB first without CRCs; the driver
        appends a CRC after every word and waits 20 ms.

        Args:
            pointer: 16-bit pointer address.
            data: Data bytes, an even number.

        Raises:
            ValueError: If pointer is not 0–0xFFFF or data has an odd length.
        """
        if not 0 <= pointer <= 0xFFFF:
            raise ValueError('pointer must be 0..0xFFFF')
        data = bytes(data)
        if len(data) % 2:
            raise ValueError('data must hold whole 16-bit words')
        words = [(data[i] << 8) | data[i + 1] for i in range(0, len(data), 2)]
        self._command(pointer, words)
