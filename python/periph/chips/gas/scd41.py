"""SCD41 photoacoustic CO₂, temperature and humidity sensor module (Sensirion).

The SCD41 speaks a command protocol over I²C (fixed address ``0x62``): a
16-bit command is written MSB first, optionally followed by a 16-bit argument
and its CRC; a response is read in a separate transaction after the command
execution time as 16-bit words, each followed by a CRC-8 (polynomial ``0x31``,
init ``0xFF``). There is no register file, so the driver uses a plain
``Connection``. Keep the bus at 100 kHz or below.

Settings commands are only accepted in idle mode. The Full driver tracks the
running measurement mode and transparently stops (500 ms, the pending sample
is lost) and restarts it around every idle-only command. Settings live in RAM
until ``persist_settings()`` stores them in the EEPROM.

Unlike the SCD40, the SCD41 also supports on-demand single-shot measurements
(CO₂ + temperature/humidity in 5 s, or temperature/humidity only in 50 ms).
"""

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


class SCD41Error(OSError):
    """SCD41 error: CRC mismatch, no new measurement within the timeout, or a failed FRC."""


class SCD41Minimal:
    """SCD41 CO₂ sensor — minimal interface.

    Construction stops any running measurement (500 ms), reads the serial
    number (presence check) and starts the standard periodic measurement
    (a new sample every 5 s). ``read()`` waits for the next sample.

    Default configuration (chip defaults, not rewritten):
        - standard periodic measurement, 5 s interval
        - automatic self-calibration on
        - temperature offset 4 °C, altitude 0 m, no pressure compensation

    Args:
        connection: Plain I²C ``Connection`` bound to address 0x62.
    """

    ADDRESS = 0x62

    CMD_START_PERIODIC = 0x21B1
    CMD_READ_MEASUREMENT = 0xEC05
    CMD_STOP_PERIODIC = 0x3F86
    CMD_SET_TEMPERATURE_OFFSET = 0x241D
    CMD_GET_TEMPERATURE_OFFSET = 0x2318
    CMD_SET_ALTITUDE = 0x2427
    CMD_GET_ALTITUDE = 0x2322
    CMD_SET_AMBIENT_PRESSURE = 0xE000
    CMD_FORCED_RECALIBRATION = 0x362F
    CMD_SET_ASC = 0x2416
    CMD_GET_ASC = 0x2313
    CMD_START_LOW_POWER_PERIODIC = 0x21AC
    CMD_DATA_READY = 0xE4B8
    CMD_PERSIST_SETTINGS = 0x3615
    CMD_SERIAL_NUMBER = 0x3682
    CMD_SELF_TEST = 0x3639
    CMD_FACTORY_RESET = 0x3632
    CMD_REINIT = 0x3646
    CMD_MEASURE_SINGLE_SHOT = 0x219D
    CMD_MEASURE_SINGLE_SHOT_RHT_ONLY = 0x2196

    MODE_IDLE = 0
    MODE_PERIODIC = 1
    MODE_LOW_POWER = 2

    _CMD_MS = 1              # execution time of reads / writes
    _STOP_MS = 500
    _FRC_MS = 400
    _PERSIST_MS = 800
    _SELF_TEST_MS = 10000
    _FACTORY_RESET_MS = 1200
    _REINIT_MS = 20
    _SINGLE_SHOT_MS = 5000
    _SINGLE_SHOT_RHT_MS = 50
    _POLL_MS = 100           # data-ready polling period in read()
    _TIMEOUT_MS = 6000       # read() timeout, standard periodic mode
    _TIMEOUT_LOW_POWER_MS = 35000

    def __init__(self, connection):
        self._connection = connection
        self._mode = self.MODE_IDLE
        self._write_command(self.CMD_STOP_PERIODIC)
        _delay_ms(self._STOP_MS)
        self._read_words(self.CMD_SERIAL_NUMBER, 3)
        self._start(self.MODE_PERIODIC)

    # --- protocol -----------------------------------------------------------------

    def _write_command(self, command, argument=None):
        data = bytes([(command >> 8) & 0xFF, command & 0xFF])
        if argument is not None:
            arg = bytes([(argument >> 8) & 0xFF, argument & 0xFF])
            data += arg + bytes([crc8(arg)])
        self._connection.write(data)

    def _read_response(self, count):
        """Read ``count`` CRC-checked words (no command written)."""
        data = bytes(self._connection.read(3 * count))
        if len(data) != 3 * count:
            raise SCD41Error('SCD41 short read')
        words = []
        for i in range(count):
            chunk = data[3 * i:3 * i + 2]
            if crc8(chunk) != data[3 * i + 2]:
                raise SCD41Error('SCD41 CRC mismatch')
            words.append((chunk[0] << 8) | chunk[1])
        return words

    def _read_words(self, command, count, delay_ms=1):
        """Write ``command``, wait ``delay_ms`` and read ``count`` CRC-checked words."""
        self._write_command(command)
        _delay_ms(delay_ms)
        return self._read_response(count)

    def _start(self, mode):
        self._write_command(self.CMD_START_LOW_POWER_PERIODIC if mode == self.MODE_LOW_POWER
                            else self.CMD_START_PERIODIC)
        self._mode = mode

    def _stop(self):
        self._write_command(self.CMD_STOP_PERIODIC)
        _delay_ms(self._STOP_MS)
        self._mode = self.MODE_IDLE

    def _data_ready(self):
        return (self._read_words(self.CMD_DATA_READY, 1)[0] & 0x07FF) != 0

    def _read_measurement(self):
        w = self._read_words(self.CMD_READ_MEASUREMENT, 3)
        return (float(w[0]), -45.0 + 175.0 * w[1] / 65536.0, 100.0 * w[2] / 65536.0)

    def _wait_ready(self):
        start = _ticks_ms()
        timeout = self._TIMEOUT_LOW_POWER_MS if self._mode == self.MODE_LOW_POWER else self._TIMEOUT_MS
        while not self._data_ready():
            if _diff_ms(_ticks_ms(), start) >= timeout:
                raise SCD41Error('SCD41 no new measurement within %d ms' % timeout)
            _delay_ms(self._POLL_MS)

    # --- Minimal API --------------------------------------------------------------

    def read(self):
        """Wait for the next sample and return CO₂, temperature and humidity.

        Polls the data-ready status (``0xE4B8``) every 100 ms for up to 6 s
        (35 s in low-power periodic mode), reads the 9-byte measurement
        (``0xEC05``) and verifies all three CRCs.

        Returns:
            dict: ``{co2_ppm, temperature_c, humidity_rh}`` — CO₂ in ppm, °C, %RH.

        Raises:
            SCD41Error: On a timeout or a CRC mismatch (no partial values).
        """
        self._wait_ready()
        co2, t, rh = self._read_measurement()
        return {'co2_ppm': co2, 'temperature_c': t, 'humidity_rh': rh}


class SCD41Full(SCD41Minimal):
    """SCD41 full interface — measurement modes, compensation and calibration.

    Extends SCD41Minimal with single values, the data-ready status, standard
    and low-power periodic modes, single-shot measurements, temperature
    offset, altitude and ambient pressure compensation, automatic
    self-calibration, forced recalibration, EEPROM persistence, serial
    number, self test, factory reset, reinit and raw command access.

    Idle-only commands (every setter and getter except
    ``set_ambient_pressure``, plus FRC, persist, serial number, self test,
    factory reset, reinit and the single-shot measurements) stop a running measurement first (500 ms, the
    pending sample is lost) and restart it in the same mode afterwards.

    Args:
        connection: Plain I²C ``Connection`` bound to address 0x62.
    """

    def _idle(self, fn):
        mode = self._mode
        if mode != self.MODE_IDLE:
            self._stop()
        try:
            return fn()
        finally:
            if mode != self.MODE_IDLE:
                self._start(mode)

    def _write_idle(self, command, value=None, delay_ms=1):
        def op():
            self._write_command(command, value)
            _delay_ms(delay_ms)
        self._idle(op)

    def _read_idle(self, command, count=1, delay_ms=1):
        return self._idle(lambda: self._read_words(command, count, delay_ms))

    # --- measurement ----------------------------------------------------------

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
        """Return whether a new measurement can be read (``0xE4B8``).

        Returns:
            bool: True when the 11 low bits of the status word are not all 0.
        """
        return self._data_ready()

    def read_measurement(self):
        """Read the measurement without waiting (``0xEC05``).

        Call after ``data_ready()`` returned True; the chip NACKs the read
        when no new sample is available. Each sample can be read only once.

        Returns:
            tuple: ``(co2_ppm, temperature_c, humidity_rh)``.

        Raises:
            SCD41Error: On a CRC mismatch.
        """
        return self._read_measurement()

    def start_periodic(self):
        """Start the standard periodic measurement (``0x21B1``, a sample every 5 s).

        A running measurement is stopped first (500 ms).
        """
        if self._mode != self.MODE_IDLE:
            self._stop()
        self._start(self.MODE_PERIODIC)

    def start_low_power_periodic(self):
        """Start the low-power periodic measurement (``0x21AC``, about every 30 s).

        A running measurement is stopped first (500 ms).
        """
        if self._mode != self.MODE_IDLE:
            self._stop()
        self._start(self.MODE_LOW_POWER)

    def stop_periodic(self):
        """Stop the periodic measurement (``0x3F86``) and wait 500 ms."""
        self._stop()

    def measure_single_shot(self):
        """Take an on-demand CO₂, temperature and humidity measurement (``0x219D``).

        Idle only: a running periodic measurement is stopped first (500 ms)
        and restarted afterwards. Blocks 5 s, then reads the measurement.
        Discard the first two single-shot readings after a power-up.

        Returns:
            tuple: ``(co2_ppm, temperature_c, humidity_rh)``.

        Raises:
            SCD41Error: On a CRC mismatch.
        """
        def op():
            self._write_command(self.CMD_MEASURE_SINGLE_SHOT)
            _delay_ms(self._SINGLE_SHOT_MS)
            return self._read_measurement()
        return self._idle(op)

    def measure_single_shot_rht_only(self):
        """Take an on-demand temperature and humidity measurement (``0x2196``).

        Idle only: a running periodic measurement is stopped first (500 ms)
        and restarted afterwards. Blocks 50 ms, then reads the measurement
        (the CO₂ word is 0 and is dropped).

        Returns:
            tuple: ``(temperature_c, humidity_rh)``.

        Raises:
            SCD41Error: On a CRC mismatch.
        """
        def op():
            self._write_command(self.CMD_MEASURE_SINGLE_SHOT_RHT_ONLY)
            _delay_ms(self._SINGLE_SHOT_RHT_MS)
            return self._read_measurement()
        _, t, rh = self._idle(op)
        return (t, rh)

    # --- compensation ---------------------------------------------------------

    def set_temperature_offset(self, kelvin):
        """Set the temperature offset for self-heating (``0x241D``, idle only).

        The offset only changes temperature and humidity, not CO₂. Sent as
        ``round(kelvin × 65536 / 175)``; the chip default is 4 K.

        Args:
            kelvin: Offset in K, 0 to about 175.

        Raises:
            ValueError: If the offset does not fit the 16-bit word.
        """
        value = int(kelvin * 65536.0 / 175.0 + 0.5) if kelvin >= 0 else -1
        if not 0 <= value <= 0xFFFF:
            raise ValueError('kelvin must be 0..174.99')
        self._write_idle(self.CMD_SET_TEMPERATURE_OFFSET, value)

    def get_temperature_offset(self):
        """Read the temperature offset (``0x2318``, idle only).

        Returns:
            float: Offset in K.
        """
        return 175.0 * self._read_idle(self.CMD_GET_TEMPERATURE_OFFSET)[0] / 65536.0

    def set_altitude(self, metres):
        """Set the sensor altitude for pressure compensation (``0x2427``, idle only).

        Args:
            metres: Altitude above sea level in m, 0–65535.

        Raises:
            ValueError: If metres is out of range.
        """
        if not 0 <= metres <= 0xFFFF:
            raise ValueError('metres must be 0..65535')
        self._write_idle(self.CMD_SET_ALTITUDE, int(metres))

    def get_altitude(self):
        """Read the sensor altitude (``0x2322``, idle only).

        Returns:
            int: Altitude in m.
        """
        return self._read_idle(self.CMD_GET_ALTITUDE)[0]

    def set_ambient_pressure(self, pressure_pa):
        """Set the ambient pressure (``0xE000``, allowed during measurement).

        Overrides the altitude compensation until the next power cycle or
        ``reinit()``. Sent as ``round(pressure_pa / 100)`` (hPa).

        Args:
            pressure_pa: Ambient pressure in Pa.

        Raises:
            ValueError: If the rounded hPa value does not fit 16 bits.
        """
        value = (int(pressure_pa) + 50) // 100 if pressure_pa >= 0 else -1
        if not 0 <= value <= 0xFFFF:
            raise ValueError('pressure_pa must be 0..6553549')
        self._write_command(self.CMD_SET_AMBIENT_PRESSURE, value)
        _delay_ms(self._CMD_MS)

    # --- calibration ----------------------------------------------------------

    def set_auto_calibration(self, enabled):
        """Enable or disable automatic self-calibration (``0x2416``, idle only).

        ASC assumes the sensor sees ≈ 400 ppm fresh air at least once a week.

        Args:
            enabled: True to enable (chip default).
        """
        self._write_idle(self.CMD_SET_ASC, 1 if enabled else 0)

    def get_auto_calibration(self):
        """Read the automatic self-calibration state (``0x2313``, idle only).

        Returns:
            bool: True when ASC is enabled.
        """
        return self._read_idle(self.CMD_GET_ASC)[0] != 0

    def force_recalibration(self, ppm):
        """Perform a forced recalibration (``0x362F``, idle only, 400 ms).

        Operate the sensor for more than 3 minutes in the target mode at a
        homogeneous, known CO₂ concentration first.

        Args:
            ppm: Reference CO₂ concentration in ppm, 0–65535.

        Returns:
            int: FRC correction in ppm (response word − 0x8000).

        Raises:
            ValueError: If ppm is out of range.
            SCD41Error: If the chip reports a failed recalibration (0xFFFF).
        """
        if not 0 <= ppm <= 0xFFFF:
            raise ValueError('ppm must be 0..65535')

        def op():
            self._write_command(self.CMD_FORCED_RECALIBRATION, int(ppm))
            _delay_ms(self._FRC_MS)
            return self._read_response(1)[0]
        word = self._idle(op)
        if word == 0xFFFF:
            raise SCD41Error('SCD41 forced recalibration failed')
        return word - 0x8000

    # --- maintenance ----------------------------------------------------------

    def persist_settings(self):
        """Store offset, altitude and ASC in the EEPROM (``0x3615``, idle only, 800 ms).

        The EEPROM endures at least 2000 write cycles — call sparingly.
        """
        self._write_idle(self.CMD_PERSIST_SETTINGS, None, self._PERSIST_MS)

    def serial_number(self):
        """Read the 48-bit serial number (``0x3682``, idle only).

        Returns:
            int: ``word0 << 32 | word1 << 16 | word2``.
        """
        w = self._read_idle(self.CMD_SERIAL_NUMBER, 3)
        return (w[0] << 32) | (w[1] << 16) | w[2]

    def self_test(self):
        """Run the built-in self test (``0x3639``, idle only, blocks 10 s).

        Returns:
            bool: True when no malfunction was detected.
        """
        return self._read_idle(self.CMD_SELF_TEST, 1, self._SELF_TEST_MS)[0] == 0

    def factory_reset(self):
        """Reset the EEPROM settings and the FRC/ASC history (``0x3632``, idle only, 1.2 s)."""
        self._write_idle(self.CMD_FACTORY_RESET, None, self._FACTORY_RESET_MS)

    def reinit(self):
        """Reload the settings from the EEPROM (``0x3646``, idle only, 20 ms)."""
        self._write_idle(self.CMD_REINIT, None, self._REINIT_MS)

    # --- raw access -----------------------------------------------------------

    def read_word(self, command):
        """Raw read: write a 16-bit command, wait 1 ms, read one CRC-checked word.

        No idle handling — the caller must respect the command's mode rules.

        Args:
            command: 16-bit command code.

        Returns:
            int: The response word.

        Raises:
            ValueError: If command is not 0–0xFFFF.
            SCD41Error: On a CRC mismatch.
        """
        if not 0 <= command <= 0xFFFF:
            raise ValueError('command must be 0..0xFFFF')
        return self._read_words(command, 1)[0]

    def write_word(self, command, value):
        """Raw write: a 16-bit command with a 16-bit argument and its CRC.

        No idle handling — the caller must respect the command's mode rules.

        Args:
            command: 16-bit command code.
            value: 16-bit argument.

        Raises:
            ValueError: If command or value is not 0–0xFFFF.
        """
        if not 0 <= command <= 0xFFFF or not 0 <= value <= 0xFFFF:
            raise ValueError('command and value must be 0..0xFFFF')
        self._write_command(command, value)
        _delay_ms(self._CMD_MS)
