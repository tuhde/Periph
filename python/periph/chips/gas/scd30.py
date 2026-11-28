"""SCD30 NDIR CO₂, temperature and humidity sensor module (Sensirion).

The SCD30 speaks a command protocol over I²C (fixed address ``0x61``): a
16-bit command is written MSB first, optionally followed by a 16-bit argument
and its CRC; a response is read in a separate transaction at least 3 ms later
as 16-bit words, each followed by a CRC-8 (polynomial ``0x31``, init ``0xFF``).
There is no register file, so the driver uses a plain ``Connection``.

The module stretches the clock for up to about 150 ms; the I²C master must
support clock stretching (on hosts that do not, lower the bus to 50 kHz or use
a bit-banged bus). Keep the bus at 100 kHz or below.

Settings written by the setters (interval, ASC, FRC, temperature offset,
altitude) are stored in the module's non-volatile memory; the driver never
rewrites them on construction.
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


def _ticks_ms():
    """Monotonic milliseconds."""
    if hasattr(time, 'ticks_ms'):
        return time.ticks_ms()
    return int(time.monotonic() * 1000) if hasattr(time, 'monotonic') else int(time.time() * 1000)


def _diff_ms(a, b):
    """Return a - b in milliseconds (wrap-safe on MicroPython)."""
    if hasattr(time, 'ticks_diff'):
        return time.ticks_diff(a, b)
    return a - b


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


class SCD30Error(OSError):
    """SCD30 data error: CRC mismatch or no new measurement within the timeout."""


class SCD30Minimal:
    """SCD30 CO₂ sensor module — minimal interface.

    Construction reads the firmware version (presence check) and the stored
    measurement interval, then starts the continuous measurement without
    pressure compensation. ``read()`` waits for the next sample.

    Default configuration (module defaults, not rewritten):
        - continuous measurement, interval 2 s
        - automatic self-calibration off
        - no altitude or ambient-pressure compensation, temperature offset 0

    Args:
        connection: Plain I²C ``Connection`` bound to address 0x61 (the master
            must support clock stretching).
    """

    ADDRESS = 0x61

    CMD_START = 0x0010
    CMD_STOP = 0x0104
    CMD_INTERVAL = 0x4600
    CMD_DATA_READY = 0x0202
    CMD_READ_MEASUREMENT = 0x0300
    CMD_ASC = 0x5306
    CMD_FRC = 0x5204
    CMD_TEMPERATURE_OFFSET = 0x5403
    CMD_ALTITUDE = 0x5102
    CMD_FIRMWARE = 0xD100
    CMD_SOFT_RESET = 0xD304

    _READ_DELAY_MS = 3       # command → response (interface description)
    _POLL_MS = 100           # data-ready polling period in read()
    _MARGIN_MS = 1000        # read() timeout = interval + margin
    _RESET_MS = 2000         # start-up after a soft reset

    def __init__(self, connection):
        self._connection = connection
        self._read_words(self.CMD_FIRMWARE, 1)
        interval = self._read_words(self.CMD_INTERVAL, 1)[0]
        self._interval = interval if 2 <= interval <= 1800 else 2
        self._pressure_pa = 0
        self._running = False
        self._start(0)

    # --- protocol -----------------------------------------------------------------

    def _write_command(self, command, argument=None):
        data = bytes([(command >> 8) & 0xFF, command & 0xFF])
        if argument is not None:
            arg = bytes([(argument >> 8) & 0xFF, argument & 0xFF])
            data += arg + bytes([crc8(arg)])
        self._connection.write(data)

    def _read_words(self, command, count):
        """Write ``command``, wait 3 ms and read ``count`` CRC-checked words."""
        self._write_command(command)
        _delay_ms(self._READ_DELAY_MS)
        data = bytes(self._connection.read(3 * count))
        if len(data) != 3 * count:
            raise SCD30Error('SCD30 short read')
        words = []
        for i in range(count):
            chunk = data[3 * i:3 * i + 2]
            if crc8(chunk) != data[3 * i + 2]:
                raise SCD30Error('SCD30 CRC mismatch')
            words.append((chunk[0] << 8) | chunk[1])
        return words

    def _start(self, pressure_pa):
        self._write_command(self.CMD_START, (pressure_pa + 50) // 100 if pressure_pa else 0)
        self._pressure_pa = pressure_pa
        self._running = True

    def _data_ready(self):
        return self._read_words(self.CMD_DATA_READY, 1)[0] == 1

    def _read_measurement(self):
        w = self._read_words(self.CMD_READ_MEASUREMENT, 6)
        raw = struct.pack('>6H', *w)
        return struct.unpack('>3f', raw)

    def _wait_ready(self):
        start = _ticks_ms()
        timeout = self._interval * 1000 + self._MARGIN_MS
        while not self._data_ready():
            if _diff_ms(_ticks_ms(), start) >= timeout:
                raise SCD30Error('SCD30 no new measurement within %d ms' % timeout)
            _delay_ms(self._POLL_MS)

    # --- Minimal API --------------------------------------------------------------

    def read(self):
        """Wait for the next sample and return CO₂, temperature and humidity.

        Polls the data-ready status (``0x0202``) every 100 ms for up to the
        measurement interval plus 1 s, reads the 18-byte measurement
        (``0x0300``) and verifies all six CRCs.

        Returns:
            dict: ``{co2_ppm, temperature_c, humidity_rh}`` — CO₂ in ppm, °C, %RH.

        Raises:
            SCD30Error: On a timeout or a CRC mismatch (no partial values).
        """
        self._wait_ready()
        co2, t, rh = self._read_measurement()
        return {'co2_ppm': co2, 'temperature_c': t, 'humidity_rh': rh}


class SCD30Full(SCD30Minimal):
    """SCD30 full interface — measurement control, calibration and compensation.

    Extends SCD30Minimal with single values, the data-ready status, start/stop
    with ambient-pressure compensation, the measurement interval, automatic
    self-calibration, forced recalibration, the temperature offset, altitude
    compensation, the firmware version, soft reset and raw command access.

    Args:
        connection: Plain I²C ``Connection`` bound to address 0x61.
    """

    def read_co2(self):
        """Wait for a fresh sample and return the CO₂ concentration.

        Returns:
            float: CO₂ in ppm.
        """
        return self.read()['co2_ppm']

    def read_temperature(self):
        """Wait for a fresh sample and return the temperature.

        Returns:
            float: Temperature in °C (temperature offset applied).
        """
        return self.read()['temperature_c']

    def read_humidity(self):
        """Wait for a fresh sample and return the relative humidity.

        Returns:
            float: Relative humidity in %RH.
        """
        return self.read()['humidity_rh']

    def data_ready(self):
        """Return whether a new measurement can be read (``0x0202``).

        Returns:
            bool: True when a sample is ready.
        """
        return self._data_ready()

    def read_measurement(self):
        """Read the current measurement without waiting (``0x0300``).

        Call after ``data_ready()`` returned True; otherwise the values may be stale.

        Returns:
            tuple: ``(co2_ppm, temperature_c, humidity_rh)``.

        Raises:
            SCD30Error: On a CRC mismatch.
        """
        return self._read_measurement()

    def start(self, pressure_pa=0):
        """Start the continuous measurement (``0x0010``).

        Args:
            pressure_pa: Ambient pressure in Pa (70 000–140 000) for pressure
                compensation, or 0 to disable it (altitude compensation applies).
                Sent as mbar, rounded to the nearest 100 Pa.

        Raises:
            ValueError: If the pressure is out of range.
        """
        if pressure_pa != 0 and not 70000 <= pressure_pa <= 140000:
            raise ValueError('pressure_pa must be 0 or 70000..140000')
        self._start(int(pressure_pa))

    def stop(self):
        """Stop the continuous measurement (``0x0104``)."""
        self._write_command(self.CMD_STOP)
        self._running = False

    def set_interval(self, seconds):
        """Set the measurement interval (``0x4600``, stored in non-volatile memory).

        Args:
            seconds: Interval in seconds, 2–1800.

        Raises:
            ValueError: If seconds is out of range.
        """
        if not 2 <= seconds <= 1800:
            raise ValueError('seconds must be 2..1800')
        self._write_command(self.CMD_INTERVAL, int(seconds))
        self._interval = int(seconds)

    def get_interval(self):
        """Read the measurement interval.

        Returns:
            int: Interval in seconds.
        """
        return self._read_words(self.CMD_INTERVAL, 1)[0]

    def set_auto_calibration(self, enabled):
        """Enable or disable automatic self-calibration (``0x5306``).

        ASC needs fresh (≈ 400 ppm) air at least once a week for about 7 days.

        Args:
            enabled: True to enable.
        """
        self._write_command(self.CMD_ASC, 1 if enabled else 0)

    def get_auto_calibration(self):
        """Read the automatic self-calibration state.

        Returns:
            bool: True when ASC is active.
        """
        return self._read_words(self.CMD_ASC, 1)[0] == 1

    def set_forced_calibration(self, ppm):
        """Apply a forced recalibration against a reference concentration (``0x5204``).

        Run the sensor for at least 2 minutes at the reference concentration first.

        Args:
            ppm: Reference CO₂ concentration, 400–2000 ppm.

        Raises:
            ValueError: If ppm is out of range.
        """
        if not 400 <= ppm <= 2000:
            raise ValueError('ppm must be 400..2000')
        self._write_command(self.CMD_FRC, int(ppm))

    def get_forced_calibration(self):
        """Read the forced recalibration reference value.

        Returns:
            int: Reference CO₂ in ppm (default 400).
        """
        return self._read_words(self.CMD_FRC, 1)[0]

    def set_temperature_offset(self, kelvin):
        """Set the temperature offset for self-heating (``0x5403``).

        A positive offset lowers the reported temperature; humidity is compensated.

        Args:
            kelvin: Offset in K, 0–655.35, rounded to 0.01 K.

        Raises:
            ValueError: If the offset is out of range.
        """
        value = int(kelvin * 100 + 0.5) if kelvin >= 0 else -1
        if not 0 <= value <= 0xFFFF:
            raise ValueError('kelvin must be 0..655.35')
        self._write_command(self.CMD_TEMPERATURE_OFFSET, value)

    def get_temperature_offset(self):
        """Read the temperature offset.

        Returns:
            float: Offset in K.
        """
        return self._read_words(self.CMD_TEMPERATURE_OFFSET, 1)[0] / 100.0

    def set_altitude(self, metres):
        """Set the altitude compensation (``0x5102``).

        Overridden by a non-zero pressure given to ``start()``.

        Args:
            metres: Altitude above sea level in m, 0–65535.

        Raises:
            ValueError: If metres is out of range.
        """
        if not 0 <= metres <= 0xFFFF:
            raise ValueError('metres must be 0..65535')
        self._write_command(self.CMD_ALTITUDE, int(metres))

    def get_altitude(self):
        """Read the altitude compensation.

        Returns:
            int: Altitude in m.
        """
        return self._read_words(self.CMD_ALTITUDE, 1)[0]

    def firmware_version(self):
        """Read the firmware version (``0xD100``).

        Returns:
            tuple: ``(major, minor)``.
        """
        w = self._read_words(self.CMD_FIRMWARE, 1)[0]
        return (w >> 8, w & 0xFF)

    def soft_reset(self):
        """Restart the module (``0xD304``) and wait 2 s.

        Stored settings survive. If the measurement was running it is restarted
        with the same ambient pressure.
        """
        self._write_command(self.CMD_SOFT_RESET)
        _delay_ms(self._RESET_MS)
        if self._running:
            self._start(self._pressure_pa)

    def read_word(self, command):
        """Raw read: write a 16-bit command and read one CRC-checked word.

        Args:
            command: 16-bit command code.

        Returns:
            int: The response word.

        Raises:
            ValueError: If command is not 0–0xFFFF.
            SCD30Error: On a CRC mismatch.
        """
        if not 0 <= command <= 0xFFFF:
            raise ValueError('command must be 0..0xFFFF')
        return self._read_words(command, 1)[0]

    def write_word(self, command, value):
        """Raw write: a 16-bit command with a 16-bit argument and its CRC.

        Args:
            command: 16-bit command code.
            value: 16-bit argument.

        Raises:
            ValueError: If command or value is not 0–0xFFFF.
        """
        if not 0 <= command <= 0xFFFF or not 0 <= value <= 0xFFFF:
            raise ValueError('command and value must be 0..0xFFFF')
        self._write_command(command, value)
