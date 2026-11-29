"""TSL2591 — very-high-sensitivity light-to-digital converter (ams OSRAM).

Two photodiodes feed two 16-bit integrating ADCs: channel 0 responds to
visible and infrared light, channel 1 to infrared. The driver combines both
counts with the ams DN40 empirical formula into an illuminance in lux
(dynamic range about 600 000 000 : 1). Gain is selectable in four steps
(low 1×, medium ≈ 25×, high ≈ 428×, maximum ≈ 9876×) and the integration
time in six steps (100–600 ms). A persistence-filtered and a no-persist
threshold window on channel 0 drive the open-drain INT pin. The I²C address
is fixed at 0x29. The same driver file is used on MicroPython, CircuitPython
and Linux hosts.

Every register access starts with the command byte ``0xA0 | register``; the
driver uses ``RegisterConnection`` with the command byte as the register and
reads both channels in one 4-byte block read (``0xB4``) so the pair belongs to
one integration. Special functions (set/clear interrupt) are single command
bytes sent with a plain write.

Args:
    connection: RegisterConnection (I²C) pointing at the device (0x29).
"""

import time

try:
    import threading as _threading
    _LINUX = True
except ImportError:
    _LINUX = False

I2C_ADDRESS = 0x29

DEVICE_ID = 0x50

GAIN_LOW = 0x00
GAIN_MEDIUM = 0x10
GAIN_HIGH = 0x20
GAIN_MAX = 0x30

ATIME_100MS = 0
ATIME_200MS = 1
ATIME_300MS = 2
ATIME_400MS = 3
ATIME_500MS = 4
ATIME_600MS = 5

SOURCE_ALS = 0x10
SOURCE_NO_PERSIST = 0x20

AUTO_GAIN_MIN_COUNT = 100
AUTO_GAIN_MAX_COUNT = 30000

_CMD = 0xA0
_CMD_FORCE_INT = 0xE4
_CMD_CLEAR_ALS = 0xE6
_CMD_CLEAR_BOTH = 0xE7
_CMD_CLEAR_NP = 0xEA

_REG_ENABLE = 0x00
_REG_CONFIG = 0x01
_REG_AILTL = 0x04
_REG_NPAILTL = 0x08
_REG_PERSIST = 0x0C
_REG_PID = 0x11
_REG_ID = 0x12
_REG_STATUS = 0x13
_REG_C0DATAL = 0x14

_ENABLE_PON = 0x01
_ENABLE_AEN = 0x02
_ENABLE_AIEN = 0x10
_ENABLE_SAI = 0x40
_ENABLE_NPIEN = 0x80

_CONFIG_SRESET = 0x80

_STATUS_AVALID = 0x01
_STATUS_SOURCES = SOURCE_ALS | SOURCE_NO_PERSIST

# PERSIST.APERS code -> consecutive out-of-range cycles.
_PERSIST_CYCLES = (0, 1, 2, 3, 5, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55, 60)

# Gains from least to most sensitive, used by auto_gain().
_GAINS = (GAIN_LOW, GAIN_MEDIUM, GAIN_HIGH, GAIN_MAX)

_GAIN_FACTOR = {GAIN_LOW: 1.0, GAIN_MEDIUM: 25.0, GAIN_HIGH: 428.0, GAIN_MAX: 9876.0}

# Glass attenuation × device factor of the ams DN40 formula.
_LUX_DF = 408.0

# AVALID poll step; the timeout is one integration time + 10 % + 10 ms.
_POLL_MS = 5

# Multiplier for every wait; tests set it to 0.0 to skip the sleeps.
_WAIT_FACTOR = 1.0


def _sleep_ms(ms):
    if _WAIT_FACTOR > 0 and ms > 0:
        time.sleep(ms * _WAIT_FACTOR / 1000.0)


def saturation_count(atime):
    """Return the full-scale ADC count of an integration time.

    Args:
        atime: ``ATIME_100MS`` … ``ATIME_600MS`` (0–5).

    Returns:
        int: 36863 for 100 ms, 65535 for 200 ms and longer.
    """
    return 36863 if atime == ATIME_100MS else 65535


def calculate_lux(ch0, ch1, gain, atime):
    """Convert raw channel counts into lux with the ams DN40 formula.

    ``cpl = (atime_ms × again) / 408``, ``lux = (ch0 − ch1) × (1 − ch1 / ch0) / cpl``
    with the nominal gain factors 1 / 25 / 428 / 9876.

    Args:
        ch0: Channel 0 count (visible + infrared).
        ch1: Channel 1 count (infrared).
        gain: ``GAIN_LOW``, ``GAIN_MEDIUM``, ``GAIN_HIGH`` or ``GAIN_MAX``.
        atime: ``ATIME_100MS`` … ``ATIME_600MS`` (0–5).

    Returns:
        float: Illuminance in lux; 0.0 for ``ch0 == 0``.

    Raises:
        ValueError: if ``gain`` or ``atime`` is not a valid setting.
    """
    if gain not in _GAIN_FACTOR:
        raise ValueError('gain must be GAIN_LOW, GAIN_MEDIUM, GAIN_HIGH or GAIN_MAX')
    if not 0 <= atime <= 5:
        raise ValueError('atime must be 0-5')
    if ch0 <= 0:
        return 0.0
    cpl = ((atime + 1) * 100.0 * _GAIN_FACTOR[gain]) / _LUX_DF
    return ((ch0 - ch1) * (1.0 - ch1 / ch0)) / cpl


class TSL2591Minimal:
    """TSL2591 high-dynamic-range ambient light sensor — minimal interface.

    Verifies the device ID, enables continuous ALS conversion at medium gain
    (≈ 25×) and 100 ms integration and reads the illuminance in lux.

    Args:
        connection: RegisterConnection (I²C) pointing at the device.
    """

    def __init__(self, connection):
        """Initialize TSL2591Minimal and run the initialization sequence.

        Reads ID (0x12) and checks 0x50, writes CONFIG ← 0x10 (medium gain,
        100 ms), ENABLE ← 0x03 (PON | AEN) and waits for STATUS.AVALID so the
        first ``read()`` returns a real measurement.

        Args:
            connection: RegisterConnection (I²C) pointing at the device.

        Raises:
            OSError: if the ID is not 0x50 or AVALID does not come up.
        """
        self._connection = connection
        if self._read_byte(_REG_ID) != DEVICE_ID:
            raise OSError('TSL2591: unexpected device ID')
        self._apply_defaults()

    def _apply_defaults(self):
        self._gain = GAIN_MEDIUM
        self._atime = ATIME_100MS
        self._enable = _ENABLE_PON | _ENABLE_AEN
        self._write_byte(_REG_CONFIG, self._gain | self._atime)
        self._write_byte(_REG_ENABLE, self._enable)
        self._wait_valid()

    def _read_byte(self, reg):
        return self._connection.read_reg(_CMD | reg, 1)[0]

    def _write_byte(self, reg, value):
        self._connection.write_reg(_CMD | reg, bytes([value & 0xFF]))

    def _wait_valid(self):
        timeout_ms = (self._atime + 1) * 110 + 10
        steps = timeout_ms // _POLL_MS + 1
        for _ in range(steps):
            if self._read_byte(_REG_STATUS) & _STATUS_AVALID:
                return
            _sleep_ms(_POLL_MS)
        raise OSError('TSL2591: timeout waiting for AVALID')

    def _read_channels(self):
        self._wait_valid()
        data = self._connection.read_reg(_CMD | _REG_C0DATAL, 4)
        return data[0] | (data[1] << 8), data[2] | (data[3] << 8)

    def _lux_from(self, ch0, ch1):
        limit = saturation_count(self._atime)
        if ch0 >= limit or ch1 >= limit:
            raise ValueError('TSL2591: channel saturated (ch0=%d, ch1=%d)' % (ch0, ch1))
        return calculate_lux(ch0, ch1, self._gain, self._atime)

    def read(self):
        """Read the illuminance.

        Waits for STATUS.AVALID (at most one integration time), reads both
        channels in one block read and applies the ams formula.

        Returns:
            float: Illuminance in lux; 0.0 when channel 0 reads 0.

        Raises:
            ValueError: if a channel is saturated (count at or above 36863 at
                100 ms, 65535 at 200 ms and longer).
            OSError: if AVALID does not come up.
        """
        ch0, ch1 = self._read_channels()
        return self._lux_from(ch0, ch1)


class TSL2591Full(TSL2591Minimal):
    """TSL2591 full interface — extends Minimal with raw counts, gain and
    integration time, auto-gain, power control, the persist and no-persist
    threshold windows, persistence, sleep-after-interrupt, special-function
    interrupt commands, status, reset and interrupt delivery.

    Args:
        connection: RegisterConnection (I²C) pointing at the device.
    """

    def __init__(self, connection):
        TSL2591Minimal.__init__(self, connection)
        self._callback = None
        self._poll_thread = None
        self._poll_stop = True
        self._int_source = None

    def _write_enable(self):
        self._write_byte(_REG_ENABLE, self._enable)

    def _write_config(self):
        self._write_byte(_REG_CONFIG, self._gain | self._atime)
        if self._enable & _ENABLE_AEN:
            # Restart the integration so AVALID only reports data taken with the new setting.
            self._write_byte(_REG_ENABLE, self._enable & ~_ENABLE_AEN)
            self._write_enable()

    def read_raw(self):
        """Read both ADC channels in one block read (waits for AVALID).

        Returns:
            tuple: ``(ch0, ch1)`` — channel 0 (visible + IR) and channel 1 (IR) counts.
        """
        return self._read_channels()

    def read_lux(self):
        """Read the illuminance; same as ``read()``.

        Returns:
            float: Illuminance in lux.

        Raises:
            ValueError: if a channel is saturated.
        """
        return self.read()

    def set_gain(self, gain):
        """Set the ADC gain (CONFIG.AGAIN).

        While the ALS is enabled the integration is restarted, so the next
        reading waits for a full integration at the new gain.

        Args:
            gain: ``GAIN_LOW``, ``GAIN_MEDIUM``, ``GAIN_HIGH`` or ``GAIN_MAX``.

        Raises:
            ValueError: on any other value.
        """
        if gain not in _GAIN_FACTOR:
            raise ValueError('gain must be GAIN_LOW, GAIN_MEDIUM, GAIN_HIGH or GAIN_MAX')
        self._gain = gain
        self._write_config()

    def get_gain(self):
        """Return the current ADC gain.

        Returns:
            int: ``GAIN_LOW`` … ``GAIN_MAX``.
        """
        return self._gain

    def set_integration_time(self, atime):
        """Set the integration time (CONFIG.ATIME).

        While the ALS is enabled the integration is restarted, so the next
        reading waits for a full integration at the new time.

        Args:
            atime: ``ATIME_100MS`` … ``ATIME_600MS`` (0–5, 100–600 ms).

        Raises:
            ValueError: on any other value.
        """
        if not 0 <= atime <= 5:
            raise ValueError('atime must be 0-5')
        self._atime = atime
        self._write_config()

    def get_integration_time(self):
        """Return the current integration time setting.

        Returns:
            int: ``ATIME_100MS`` … ``ATIME_600MS`` (0–5).
        """
        return self._atime

    def integration_time(self):
        """Return the current integration time.

        Returns:
            float: Integration time in s, ``(ATIME + 1) × 0.1``.
        """
        return (self._atime + 1) * 0.1

    def auto_gain(self, min_count=AUTO_GAIN_MIN_COUNT, max_count=AUTO_GAIN_MAX_COUNT):
        """Raise or lower the gain until channel 0 lies within the limits.

        Starting from the current gain, steps one gain up while channel 0 is
        below ``min_count`` and one gain down while it is above ``max_count``
        or a channel saturates, waiting for a fresh integration after every
        change. Stops at the end of the gain range. The chosen gain stays
        active; the integration time is not changed.

        Args:
            min_count: Lower channel-0 limit in counts (default 100).
            max_count: Upper channel-0 limit in counts (default 30000).

        Returns:
            int: The selected gain (``GAIN_LOW`` … ``GAIN_MAX``).
        """
        index = _GAINS.index(self._gain)
        for _ in range(2 * len(_GAINS)):
            ch0, ch1 = self._read_channels()
            limit = saturation_count(self._atime)
            if (ch0 > max_count or ch0 >= limit or ch1 >= limit) and index > 0:
                index -= 1
            elif ch0 < min_count and index < len(_GAINS) - 1:
                index += 1
            else:
                break
            self.set_gain(_GAINS[index])
        return self._gain

    def enable(self):
        """Power up and enable the ALS (ENABLE.PON | AEN); keeps the interrupt enables.

        The first valid reading follows after one integration time.
        """
        self._enable |= _ENABLE_PON | _ENABLE_AEN
        self._write_enable()

    def disable(self):
        """Power down (ENABLE.PON = AEN = 0); keeps the interrupt enables."""
        self._enable &= ~(_ENABLE_PON | _ENABLE_AEN)
        self._write_enable()

    def data_valid(self):
        """Report whether an integration has completed since the ALS was enabled.

        Returns:
            bool: STATUS.AVALID.
        """
        return bool(self._read_byte(_REG_STATUS) & _STATUS_AVALID)

    def set_thresholds(self, low, high, no_persist=False):
        """Set a channel-0 interrupt window (one 4-byte auto-increment write).

        Args:
            low: Low threshold, channel-0 counts 0–65535.
            high: High threshold, channel-0 counts 0–65535.
            no_persist: False for the persist window ``AILT``/``AIHT``, True
                for the no-persist window ``NPAILT``/``NPAIHT``.

        Raises:
            ValueError: if a value is outside 0–65535.
        """
        for value in (low, high):
            if not 0 <= value <= 0xFFFF:
                raise ValueError('threshold must be 0-65535')
        reg = _REG_NPAILTL if no_persist else _REG_AILTL
        self._connection.write_reg(_CMD | reg, bytes([low & 0xFF, low >> 8, high & 0xFF, high >> 8]))

    def set_persistence(self, cycles):
        """Set the persist filter (PERSIST.APERS).

        Args:
            cycles: Consecutive out-of-range cycles 0–60; rounded to the
                nearest valid value (0, 1, 2, 3, 5, 10, 15, …, 60, ties go down).
                0 interrupts on every ALS cycle.

        Raises:
            ValueError: if ``cycles`` is outside 0–60.
        """
        if not 0 <= cycles <= 60:
            raise ValueError('cycles must be 0-60')
        best = 0
        for code, value in enumerate(_PERSIST_CYCLES):
            if abs(value - cycles) < abs(_PERSIST_CYCLES[best] - cycles):
                best = code
        self._write_byte(_REG_PERSIST, best)

    def set_sleep_after_interrupt(self, enabled):
        """Set ENABLE.SAI: power down at the end of the ALS cycle that raised an interrupt.

        Args:
            enabled: True to sleep after an interrupt.
        """
        if enabled:
            self._enable |= _ENABLE_SAI
        else:
            self._enable &= ~_ENABLE_SAI
        self._write_enable()

    def force_interrupt(self):
        """Force AINT and NPINTR (special function 0xE4); clear with ``clear_interrupt(both=True)``."""
        self._connection.write(bytes([_CMD_FORCE_INT]))

    def clear_interrupt(self, no_persist=False, both=False):
        """Clear an interrupt with a special function command.

        Args:
            no_persist: Clear the no-persist interrupt (0xEA) instead of the ALS one (0xE6).
            both: Clear both interrupts (0xE7); overrides ``no_persist``.
        """
        if both:
            cmd = _CMD_CLEAR_BOTH
        elif no_persist:
            cmd = _CMD_CLEAR_NP
        else:
            cmd = _CMD_CLEAR_ALS
        self._connection.write(bytes([cmd]))

    def status(self):
        """Read and decode STATUS.

        Returns:
            dict: ``{'avalid': bool, 'aint': bool, 'npintr': bool}``.
        """
        value = self._read_byte(_REG_STATUS)
        return {
            'avalid': bool(value & _STATUS_AVALID),
            'aint': bool(value & SOURCE_ALS),
            'npintr': bool(value & SOURCE_NO_PERSIST),
        }

    def device_id(self):
        """Read the ID register.

        Returns:
            int: Device ID (0x50 for the TSL2591 / TSL25911).
        """
        return self._read_byte(_REG_ID)

    def reset(self):
        """Reset the chip (CONFIG.SRESET) and re-apply the Minimal defaults.

        Restores medium gain, 100 ms, ALS enabled and interrupts off, then
        waits for the first valid integration. The chip may not acknowledge
        the reset write; that error is ignored.
        """
        try:
            self._write_byte(_REG_CONFIG, _CONFIG_SRESET)
        except OSError:
            pass
        _sleep_ms(10)
        self._apply_defaults()

    def lux_from_raw(self, ch0, ch1, gain, atime):
        """Compute lux from raw counts (pure computation, no bus access).

        Args:
            ch0: Channel 0 count.
            ch1: Channel 1 count.
            gain: ``GAIN_LOW`` … ``GAIN_MAX``.
            atime: ``ATIME_100MS`` … ``ATIME_600MS`` (0–5).

        Returns:
            float: Illuminance in lux; 0.0 for ``ch0 == 0``.
        """
        return calculate_lux(ch0, ch1, gain, atime)

    def enable_interrupt(self, source):
        """Enable interrupt sources on the INT pin.

        Args:
            source: ``SOURCE_ALS`` (ENABLE.AIEN), ``SOURCE_NO_PERSIST``
                (ENABLE.NPIEN) or both or-ed.
        """
        if source & SOURCE_ALS:
            self._enable |= _ENABLE_AIEN
        if source & SOURCE_NO_PERSIST:
            self._enable |= _ENABLE_NPIEN
        self._write_enable()

    def disable_interrupt(self, source):
        """Disable interrupt sources.

        Args:
            source: ``SOURCE_ALS``, ``SOURCE_NO_PERSIST`` or both or-ed.
        """
        if source & SOURCE_ALS:
            self._enable &= ~_ENABLE_AIEN
        if source & SOURCE_NO_PERSIST:
            self._enable &= ~_ENABLE_NPIEN
        self._write_enable()

    def poll_interrupt(self):
        """Read STATUS and clear the reported interrupts.

        Returns:
            int: The pending sources (``SOURCE_ALS`` | ``SOURCE_NO_PERSIST``),
            0 if none.
        """
        sources = self._read_byte(_REG_STATUS) & _STATUS_SOURCES
        if sources == _STATUS_SOURCES:
            self.clear_interrupt(both=True)
        elif sources == SOURCE_NO_PERSIST:
            self.clear_interrupt(no_persist=True)
        elif sources == SOURCE_ALS:
            self.clear_interrupt()
        return sources

    def on_interrupt(self, callback, int_pin=None):
        """Subscribe to INT (falling edge).

        ``callback(status)`` receives the pending sources as returned by
        ``poll_interrupt()``, which also clears them. With a pin the handler
        runs on the edge; without one a polling thread (Linux) calls
        ``poll_interrupt()`` once per integration time.

        Args:
            callback: Callable(status: int).
            int_pin: Optional InputPin overriding connection.int_pin.
        """
        self._callback = callback
        pin = int_pin if int_pin is not None else getattr(self._connection, 'int_pin', None)
        if pin is not None:
            from periph.connection.input_pin import InputPin
            pin.on_edge(self._int_handler, InputPin.FALLING)
            self._int_source = pin
        elif _LINUX:
            self._poll_stop = False
            self._poll_thread = _threading.Thread(target=self._poll_loop, daemon=True)
            self._poll_thread.start()

    def off_interrupt(self):
        """Unsubscribe and stop delivery."""
        self._poll_stop = True
        src = self._int_source
        if src is not None:
            src.off_edge(self._int_handler)
            self._int_source = None
        self._callback = None

    def _int_handler(self):
        sources = self.poll_interrupt()
        if sources and self._callback:
            self._callback(sources)

    def _poll_loop(self):
        while not self._poll_stop:
            sources = self.poll_interrupt()
            if sources and self._callback:
                self._callback(sources)
            time.sleep(self.integration_time())
