"""SGP30 MOx gas sensor module (Sensirion) — TVOC and CO₂eq.

The SGP30 speaks a command protocol over I²C (fixed address ``0x58``): a
16-bit command is written MSB first, optionally followed by parameter words
each with a CRC-8 (polynomial ``0x31``, init ``0xFF``); the response is read
in a separate transaction after the measurement duration as 16-bit words,
each followed by a CRC-8. There is no register file, so the driver uses a
plain ``Connection``.

The SGP30 is a **1.8 V device** (VDD and VDDH 1.62–1.98 V). The on-chip
air-quality algorithm needs ``Measure_air_quality`` once per second; the
caller owns that cadence (the driver never sleeps between measurements).
The first 15 s after ``Init_air_quality`` return 400 ppm / 0 ppb.
"""

import math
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


class SGP30Error(OSError):
    """SGP30 error: a CRC mismatch, a short read or a missing general-call connection."""


class SGP30Minimal:
    """SGP30 gas sensor — minimal interface.

    Construction reads the 48-bit serial ID (presence check) and sends
    ``Init_air_quality``. Call ``read()`` once per second.

    Default configuration (chip defaults, not rewritten):
        - humidity compensation with the on-chip default 11.57 g/m³
        - no baseline restore (the algorithm starts from scratch)

    Args:
        connection: Plain I²C ``Connection`` bound to address 0x58.
    """

    ADDRESS = 0x58

    CMD_INIT_AIR_QUALITY = 0x2003
    CMD_MEASURE_AIR_QUALITY = 0x2008
    CMD_GET_BASELINE = 0x2015
    CMD_SET_BASELINE = 0x201E
    CMD_SET_HUMIDITY = 0x2061
    CMD_MEASURE_TEST = 0x2032
    CMD_GET_FEATURE_SET = 0x202F
    CMD_MEASURE_RAW = 0x2050
    CMD_GET_SERIAL_ID = 0x3682
    GENERAL_CALL_RESET = 0x06

    SELF_TEST_PASSED = 0xD400

    _INIT_MS = 10
    _MEASURE_MS = 12
    _RAW_MS = 25
    _BASELINE_MS = 10
    _HUMIDITY_MS = 10
    _TEST_MS = 220
    _FEATURE_MS = 10
    _SERIAL_MS = 1
    _RESET_MS = 1
    _CMD_MS = 10

    def __init__(self, connection):
        self._connection = connection
        self._read_words(self.CMD_GET_SERIAL_ID, 3, self._SERIAL_MS)
        self._init_air_quality()

    # --- protocol -----------------------------------------------------------------

    def _write_command(self, command, words=()):
        data = bytearray([(command >> 8) & 0xFF, command & 0xFF])
        for w in words:
            pair = bytes([(w >> 8) & 0xFF, w & 0xFF])
            data += pair + bytes([crc8(pair)])
        self._connection.write(bytes(data))

    def _read_response(self, count):
        """Read ``count`` CRC-checked words (no command written)."""
        data = bytes(self._connection.read(3 * count))
        if len(data) != 3 * count:
            raise SGP30Error('SGP30 short read')
        words = []
        for i in range(count):
            chunk = data[3 * i:3 * i + 2]
            if crc8(chunk) != data[3 * i + 2]:
                raise SGP30Error('SGP30 CRC mismatch')
            words.append((chunk[0] << 8) | chunk[1])
        return words

    def _read_words(self, command, count, delay_ms):
        """Write ``command``, wait ``delay_ms`` and read ``count`` CRC-checked words."""
        self._write_command(command)
        _delay_ms(delay_ms)
        return self._read_response(count)

    def _init_air_quality(self):
        self._write_command(self.CMD_INIT_AIR_QUALITY)
        _delay_ms(self._INIT_MS)

    # --- Minimal API --------------------------------------------------------------

    def read(self):
        """Measure the air quality and return CO₂eq and TVOC.

        Sends ``Measure_air_quality`` (``0x2008``), waits 12 ms and reads and
        CRC-checks both words. Call once per second; the first 15 s after
        ``Init_air_quality`` return 400 ppm / 0 ppb.

        Returns:
            dict: ``{co2eq_ppm, tvoc_ppb}`` — CO₂ equivalent in ppm, TVOC in ppb.

        Raises:
            SGP30Error: On a CRC mismatch or a short read (no partial values).
        """
        w = self._read_words(self.CMD_MEASURE_AIR_QUALITY, 2, self._MEASURE_MS)
        return {'co2eq_ppm': w[0], 'tvoc_ppb': w[1]}


class SGP30Full(SGP30Minimal):
    """SGP30 full interface — raw signals, baseline, humidity and diagnostics.

    Extends SGP30Minimal with single values, the raw H₂/ethanol signals,
    baseline read-out and restore, absolute-humidity compensation (direct or
    from relative humidity and temperature), the self-test, feature set,
    serial ID, the general-call soft reset and raw command access.

    Args:
        connection: Plain I²C ``Connection`` bound to address 0x58.
    """

    # --- measurement ----------------------------------------------------------

    def read_co2eq(self):
        """Measure and return the CO₂ equivalent (one air-quality measurement).

        Returns:
            int: CO₂eq in ppm (400–60000).
        """
        return self.read()['co2eq_ppm']

    def read_tvoc(self):
        """Measure and return the total VOC (one air-quality measurement).

        Returns:
            int: TVOC in ppb (0–60000).
        """
        return self.read()['tvoc_ppb']

    def read_raw(self):
        """Read the raw H₂ and ethanol signals (``Measure_raw_signals``, ``0x2050``, 25 ms).

        The signals relate to the concentration by
        ``ln(c / c_ref) = (s_ref - s_out) / 512``.

        Returns:
            tuple: ``(h2_signal, ethanol_signal)`` as raw 16-bit ticks.
        """
        w = self._read_words(self.CMD_MEASURE_RAW, 2, self._RAW_MS)
        return (w[0], w[1])

    # --- baseline -------------------------------------------------------------

    def get_baseline(self):
        """Read the algorithm baseline (``Get_baseline``, ``0x2015``, 10 ms).

        Store it in non-volatile memory and restore it with ``set_baseline()``
        after the next ``init_air_quality()``.

        Returns:
            tuple: ``(co2eq, tvoc)`` baseline words.
        """
        w = self._read_words(self.CMD_GET_BASELINE, 2, self._BASELINE_MS)
        return (w[0], w[1])

    def set_baseline(self, co2eq, tvoc):
        """Restore the algorithm baseline (``Set_baseline``, ``0x201E``, 10 ms).

        Only valid after ``init_air_quality()``. The chip takes the words in
        the order (TVOC, CO₂eq); the driver hides the swap.

        Args:
            co2eq: CO₂eq baseline word from ``get_baseline()``.
            tvoc: TVOC baseline word from ``get_baseline()``.

        Raises:
            ValueError: If a value is not 0–0xFFFF.
        """
        if not 0 <= co2eq <= 0xFFFF or not 0 <= tvoc <= 0xFFFF:
            raise ValueError('baseline values must be 0..0xFFFF')
        self._write_command(self.CMD_SET_BASELINE, (int(tvoc), int(co2eq)))
        _delay_ms(self._BASELINE_MS)

    # --- humidity compensation ------------------------------------------------

    def set_humidity(self, absolute_humidity_g_m3):
        """Set the absolute humidity for compensation (``Set_humidity``, ``0x2061``).

        Sent as ``round(g/m³ × 256)`` (8.8 fixed point). ``0`` turns the
        compensation off.

        Args:
            absolute_humidity_g_m3: Absolute humidity in g/m³, 0 or 1/256–255.996.

        Raises:
            ValueError: If the value does not fit the 8.8 word.
        """
        value = int(absolute_humidity_g_m3 * 256.0 + 0.5) if absolute_humidity_g_m3 >= 0 else -1
        if not 0 <= value <= 0xFFFF:
            raise ValueError('absolute_humidity_g_m3 must be 0..255.996')
        self._write_command(self.CMD_SET_HUMIDITY, (value,))
        _delay_ms(self._HUMIDITY_MS)

    def set_humidity_from_rh(self, humidity_rh, temperature_c):
        """Convert relative humidity and temperature to absolute humidity and set it.

        Uses ``216.7 × (RH/100 × 6.112 × exp(17.62 T / (243.12 + T))) / (273.15 + T)``.

        Args:
            humidity_rh: Relative humidity in %RH (0–100).
            temperature_c: Temperature in °C.

        Returns:
            float: The absolute humidity sent, in g/m³.
        """
        ah = absolute_humidity(humidity_rh, temperature_c)
        self.set_humidity(ah)
        return ah

    # --- algorithm and diagnostics --------------------------------------------

    def init_air_quality(self):
        """Send ``Init_air_quality`` (``0x2003``, 10 ms).

        Restarts the 15 s initialisation phase; restore a baseline after it.
        """
        self._init_air_quality()

    def self_test(self):
        """Run the on-chip self-test (``Measure_test``, ``0x2032``, 220 ms).

        Production test — do not use after ``init_air_quality()`` (it
        disturbs the running algorithm; re-run ``init_air_quality()``).

        Returns:
            bool: True if the result is ``0xD400``.
        """
        return self._read_words(self.CMD_MEASURE_TEST, 1, self._TEST_MS)[0] == self.SELF_TEST_PASSED

    def feature_set(self):
        """Read the feature-set version (``0x202F``, 10 ms).

        Returns:
            int: Feature-set word, e.g. ``0x0020`` (product type 0).
        """
        return self._read_words(self.CMD_GET_FEATURE_SET, 1, self._FEATURE_MS)[0]

    def serial_id(self):
        """Read the 48-bit serial ID (``0x3682``, 0.5 ms).

        Returns:
            int: ``word0 << 32 | word1 << 16 | word2``.
        """
        w = self._read_words(self.CMD_GET_SERIAL_ID, 3, self._SERIAL_MS)
        return (w[0] << 32) | (w[1] << 16) | w[2]

    def soft_reset(self, general_call):
        """Send the general-call soft reset and restart the algorithm.

        Writes ``0x06`` to the general-call address ``0x00``, waits 1 ms and
        re-runs ``init_air_quality()``. The reset reaches *every* device on
        the bus that supports the general call — use a dedicated bus.

        Args:
            general_call: Plain ``Connection`` bound to I²C address 0x00.

        Raises:
            SGP30Error: If no general-call connection is given.
        """
        if general_call is None:
            raise SGP30Error('SGP30 soft reset needs a connection bound to address 0x00')
        general_call.write(bytes([self.GENERAL_CALL_RESET]))
        _delay_ms(self._RESET_MS)
        self._init_air_quality()

    # --- raw access -----------------------------------------------------------

    def read_word(self, command):
        """Raw read: write a 16-bit command, wait 10 ms, read one CRC-checked word.

        Args:
            command: 16-bit command code.

        Returns:
            int: The response word.

        Raises:
            ValueError: If command is not 0–0xFFFF.
            SGP30Error: On a CRC mismatch.
        """
        if not 0 <= command <= 0xFFFF:
            raise ValueError('command must be 0..0xFFFF')
        return self._read_words(command, 1, self._CMD_MS)[0]

    def write_command(self, command, data=b''):
        """Raw write: a 16-bit command followed by parameter words with CRCs.

        ``data`` holds the parameter words MSB first without CRCs; the driver
        appends a CRC after every word and waits 10 ms.

        Args:
            command: 16-bit command code.
            data: Parameter bytes, an even number.

        Raises:
            ValueError: If command is not 0–0xFFFF or data has an odd length.
        """
        if not 0 <= command <= 0xFFFF:
            raise ValueError('command must be 0..0xFFFF')
        data = bytes(data)
        if len(data) % 2:
            raise ValueError('data must hold whole 16-bit words')
        words = [(data[i] << 8) | data[i + 1] for i in range(0, len(data), 2)]
        self._write_command(command, words)
        _delay_ms(self._CMD_MS)


def absolute_humidity(humidity_rh, temperature_c):
    """Absolute humidity in g/m³ from relative humidity and temperature.

    Args:
        humidity_rh: Relative humidity in %RH.
        temperature_c: Temperature in °C.

    Returns:
        float: Absolute humidity in g/m³.
    """
    t = temperature_c
    return 216.7 * (humidity_rh / 100.0 * 6.112 * math.exp(17.62 * t / (243.12 + t))) / (273.15 + t)
