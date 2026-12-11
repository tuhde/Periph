"""VCNL4200 — long-distance proximity and ambient light sensor (Vishay Semiconductors).

Combines a long-distance proximity sensor (PS, 12- or 16-bit output, external
940 nm IRED driven by the on-chip current sink at 50–200 mA, cancellation,
sunlight cancellation and protection, smart persistence, multi-pulse,
active-force mode), a 16-bit ambient-light sensor (ALS, 0.003–0.024 lx/step)
and a white channel. ALS and PS share the open-drain INT pin with independent
thresholds; a logic-output mode turns INT into a close/away output. The I²C address is fixed at 0x51. The same driver file is
used on MicroPython, CircuitPython and Linux hosts.

Every command code selects a 16-bit register transferred low byte first; the
low and high byte of 0x00, 0x03 and 0x04 hold unrelated settings, so every
field change reads the whole word, modifies the field and writes the word back
(the reserved high byte of 0x00 stays at 0x01).

Args:
    connection: RegisterConnection (I²C) pointing at the device (0x51).
"""

import time

try:
    import threading as _threading
    _LINUX = True
except ImportError:
    _LINUX = False

I2C_ADDRESS = 0x51

DEVICE_ID = 0x1058
DEVICE_ID_MASK = 0xF0FF

SOURCE_PS_AWAY = 0x01
SOURCE_PS_CLOSE = 0x02
SOURCE_ALS_HIGH = 0x10
SOURCE_ALS_LOW = 0x20
FLAG_SUNLIGHT_PROTECT = 0x40
FLAG_PS_SATURATED = 0x80

_SOURCES_ALS = SOURCE_ALS_HIGH | SOURCE_ALS_LOW
_SOURCES_PS = SOURCE_PS_AWAY | SOURCE_PS_CLOSE

_REG_ALS_CONF = 0x00
_REG_ALS_THDH = 0x01
_REG_ALS_THDL = 0x02
_REG_PS_CONF12 = 0x03
_REG_PS_CONF3_MS = 0x04
_REG_PS_CANC = 0x05
_REG_PS_THDL = 0x06
_REG_PS_THDH = 0x07
_REG_PS_DATA = 0x08
_REG_ALS_DATA = 0x09
_REG_WHITE_DATA = 0x0A
_REG_INT_FLAG = 0x0D
_REG_ID = 0x0E

# ALS_CONF (0x00, low byte)
_ALS_IT_MASK = 0x00C0
_ALS_INT_SWITCH = 0x0020
_ALS_PERS_MASK = 0x000C
_ALS_INT_EN = 0x0002
_ALS_SD = 0x0001

# PS_CONF1 (0x03 low byte) / PS_CONF2 (0x03 high byte)
_PS_DUTY_MASK = 0x00C0
_PS_PERS_MASK = 0x0030
_PS_IT_MASK = 0x000E
_PS_SD = 0x0001
_PS_HD = 0x0800
_PS_INT_CLOSE = 0x0100
_PS_INT_AWAY = 0x0200

# PS_CONF3 (0x04 low byte) / PS_MS (0x04 high byte)
_PS_MPS_MASK = 0x0060
_PS_SMART_PERS = 0x0010
_PS_AF = 0x0008
_PS_TRIG = 0x0004
_PS_SC_ADV = 0x0002
_PS_SC_EN = 0x0001
_PS_MS = 0x2000
_PS_SP = 0x1000
_PS_SPO = 0x0800
_LED_I_MASK = 0x0700
_PS_SUNLIGHT_MASK = _PS_SC_EN | _PS_SC_ADV | _PS_SP | _PS_SPO

# Minimal defaults: ALS 50 ms on (reserved high byte 0x01); PS duty 1/160, 1T,
# on, 16 bit; 50 mA.
_DEFAULT_ALS_CONF = 0x0100
_DEFAULT_PS_CONF12 = 0x0800
_DEFAULT_PS_CONF3_MS = 0x0000

_ALS_IT_MS = (50, 100, 200, 400)
_ALS_SENSITIVITY = {50: 0.024, 100: 0.012, 200: 0.006, 400: 0.003}
_ALS_MAX_RANGE = {50: 1573, 100: 786, 200: 393, 400: 197}
_ALS_PERS = (1, 2, 4, 8)
_PS_DUTY = (160, 320, 640, 1280)
_PS_IT = (1.0, 1.5, 2.0, 4.0, 8.0, 9.0)
_PS_MPS = (1, 2, 4, 8)
_LED_MA = (50, 75, 100, 120, 140, 160, 180, 200)

# First ALS result after power-on (50 ms integration + margin).
_INIT_WAIT_MS = 60
# One active-force PS cycle; the datasheet gives no bound, 30 ms covers 9T x 8 pulses.
_TRIGGER_WAIT_MS = 30
# Polling interval of the Linux fallback thread in on_interrupt().
_POLL_INTERVAL_MS = 100

# Multiplier for every wait; tests set it to 0.0 to skip the sleeps.
_WAIT_FACTOR = 1.0


def _sleep_ms(ms):
    if _WAIT_FACTOR > 0 and ms > 0:
        time.sleep(ms * _WAIT_FACTOR / 1000.0)


def als_sensitivity(milliseconds):
    """Return the ALS resolution of an integration time.

    Args:
        milliseconds: 50, 100, 200 or 400.

    Returns:
        float: lx per count (0.024, 0.012, 0.006 or 0.003).

    Raises:
        ValueError: if ``milliseconds`` is not a valid integration time.
    """
    if milliseconds not in _ALS_SENSITIVITY:
        raise ValueError('milliseconds must be 50, 100, 200 or 400')
    return _ALS_SENSITIVITY[milliseconds]


def als_max_range(milliseconds):
    """Return the maximum ALS detection range of an integration time.

    Args:
        milliseconds: 50, 100, 200 or 400.

    Returns:
        float: the datasheet range in lx (1573, 786, 393 or 197).

    Raises:
        ValueError: if ``milliseconds`` is not a valid integration time.
    """
    als_sensitivity(milliseconds)
    return float(_ALS_MAX_RANGE[milliseconds])


def _must_be(name, table):
    values = ['%g' % v for v in table]
    return '%s must be %s or %s' % (name, ', '.join(values[:-1]), values[-1])


def _index(table, value, message):
    for i, entry in enumerate(table):
        if entry == value:
            return i
    raise ValueError(message)


class VCNL4200Minimal:
    """VCNL4200 proximity and ambient light sensor — minimal interface.

    Verifies the device ID, powers on the ALS (50 ms integration,
    0.024 lx/count) and the PS (16-bit output, duty 1/160, 1T, 50 mA IRED)
    and waits for the first ALS result.

    Args:
        connection: RegisterConnection (I²C) pointing at the device.

    Raises:
        OSError: if the ID register does not read 0x1058 (mask 0xF0FF).
    """

    # Per-chip parameters; VCNL4040Minimal (vcnl4040.py) overrides them.
    _NAME = 'VCNL4200'
    _DEVICE_ID = DEVICE_ID
    _DEVICE_ID_MASK = DEVICE_ID_MASK
    _REG_INT_FLAG = _REG_INT_FLAG
    _REG_ID = _REG_ID
    _ALS_IT_MS = _ALS_IT_MS
    _ALS_SENSITIVITY = _ALS_SENSITIVITY
    _PS_DUTY = _PS_DUTY
    _PS_IT = _PS_IT
    _PS_MS = _PS_MS
    _INIT_WAIT_MS = _INIT_WAIT_MS
    _TRIGGER_WAIT_MS = _TRIGGER_WAIT_MS
    _DEFAULT_ALS_CONF = _DEFAULT_ALS_CONF
    _DEFAULT_PS_CONF12 = _DEFAULT_PS_CONF12
    _DEFAULT_PS_CONF3_MS = _DEFAULT_PS_CONF3_MS
    _sleep_ms = staticmethod(_sleep_ms)

    def __init__(self, connection):
        self._connection = connection
        self._als_it_ms = self._ALS_IT_MS[0]
        self._ps_bits = 16
        if self._read_word(self._REG_ID) & self._DEVICE_ID_MASK != self._DEVICE_ID:
            raise OSError(self._NAME + ' not found (ID mismatch)')
        self._write_word(_REG_ALS_CONF, self._DEFAULT_ALS_CONF)
        self._write_word(_REG_PS_CONF12, self._DEFAULT_PS_CONF12)
        self._write_word(_REG_PS_CONF3_MS, self._DEFAULT_PS_CONF3_MS)
        self._sleep_ms(self._INIT_WAIT_MS)

    def _read_word(self, cmd):
        buf = self._connection.read_reg(cmd, 2)
        return buf[0] | (buf[1] << 8)

    def _write_word(self, cmd, value):
        self._connection.write_reg(cmd, bytes([value & 0xFF, (value >> 8) & 0xFF]))

    def read_proximity(self):
        """Read the proximity output.

        Returns:
            int: PS_DATA counts (0–65535, 0–4095 at 12 bit); larger = closer.
        """
        return self._read_word(_REG_PS_DATA)

    def read_lux(self):
        """Read the ambient light in lux.

        Returns:
            float: ALS_DATA × the sensitivity of the current integration
            time (0.024 lx/count at the 50 ms default).
        """
        return self._read_word(_REG_ALS_DATA) * self._ALS_SENSITIVITY[self._als_it_ms]


class _VCNL4x00Full(VCNL4200Minimal):
    """Full interface shared by the VCNL4200 and the VCNL4040 (vcnl4040.py),
    which differ only in register addresses, value tables and a few chip-only
    settings. Use VCNL4200Full or VCNL4040Full.
    """

    def __init__(self, connection):
        super().__init__(connection)
        self._logic_output = False
        self._callback = None
        self._int_source = None
        self._poll_stop = True
        self._poll_thread = None

    def _update(self, cmd, mask, value):
        word = self._read_word(cmd)
        self._write_word(cmd, (word & ~mask & 0xFFFF) | (value & mask))

    def _set_bit(self, cmd, bit, on):
        self._update(cmd, bit, bit if on else 0)

    # --- raw channels -------------------------------------------------

    def read_als(self):
        """Read the raw ALS output.

        Returns:
            int: ALS_DATA counts (0–65535).
        """
        return self._read_word(_REG_ALS_DATA)

    def read_white(self):
        """Read the raw white-channel output (on the VCNL4040 enable it with set_white_channel).

        Returns:
            int: WHITE_DATA counts (0–65535).
        """
        return self._read_word(_REG_WHITE_DATA)

    # --- ALS configuration ---------------------------------------------

    def set_als_integration_time(self, milliseconds):
        """Set the ALS integration time (ALS_IT).

        Longer times give finer resolution and a smaller range:
        50 ms = 0.024 lx/count (1573 lx), 100 ms = 0.012, 200 ms = 0.006,
        400 ms = 0.003 lx/count (197 lx). VCNL4040: 80 ms = 0.1 lx/count
        (6553.5 lx), 160 ms = 0.05, 320 ms = 0.025, 640 ms = 0.0125 lx/count.

        Args:
            milliseconds: 50, 100, 200 or 400 (VCNL4040: 80, 160, 320 or 640).

        Raises:
            ValueError: if ``milliseconds`` is not a valid integration time.
        """
        code = _index(self._ALS_IT_MS, milliseconds, _must_be('milliseconds', self._ALS_IT_MS))
        self._update(_REG_ALS_CONF, _ALS_IT_MASK, code << 6)
        self._als_it_ms = milliseconds

    def get_als_integration_time(self):
        """Read the ALS integration time.

        Returns:
            int: 50, 100, 200 or 400 ms (VCNL4040: 80, 160, 320 or 640 ms).
        """
        self._als_it_ms = self._ALS_IT_MS[(self._read_word(_REG_ALS_CONF) & _ALS_IT_MASK) >> 6]
        return self._als_it_ms

    def set_als_persistence(self, count):
        """Set how many consecutive out-of-window ALS results raise the interrupt.

        Args:
            count: 1, 2, 4 or 8.

        Raises:
            ValueError: if ``count`` is not valid.
        """
        code = _index(_ALS_PERS, count, 'count must be 1, 2, 4 or 8')
        self._update(_REG_ALS_CONF, _ALS_PERS_MASK, code << 2)

    def als_enable(self):
        """Power on the ALS (ALS_SD = 0)."""
        self._set_bit(_REG_ALS_CONF, _ALS_SD, False)

    def als_disable(self):
        """Shut down the ALS (ALS_SD = 1)."""
        self._set_bit(_REG_ALS_CONF, _ALS_SD, True)

    def set_als_thresholds(self, low, high):
        """Set the ALS interrupt window in counts.

        Convert lux with ``counts = lux / als_sensitivity(ms)``.

        Args:
            low: ALS_THDL, 0–65535.
            high: ALS_THDH, 0–65535.

        Raises:
            ValueError: if a threshold is out of range.
        """
        for value in (low, high):
            if not 0 <= value <= 0xFFFF:
                raise ValueError('thresholds must be 0-65535')
        self._write_word(_REG_ALS_THDL, low)
        self._write_word(_REG_ALS_THDH, high)

    def get_als_thresholds(self):
        """Read the ALS interrupt window.

        Returns:
            tuple: (low, high) counts.
        """
        return (self._read_word(_REG_ALS_THDL), self._read_word(_REG_ALS_THDH))

    # --- PS configuration ----------------------------------------------

    def ps_enable(self):
        """Power on the PS (PS_SD = 0)."""
        self._set_bit(_REG_PS_CONF12, _PS_SD, False)

    def ps_disable(self):
        """Shut down the PS (PS_SD = 1)."""
        self._set_bit(_REG_PS_CONF12, _PS_SD, True)

    def set_ps_resolution(self, bits):
        """Select a 12- or 16-bit PS output (PS_HD).

        Change it before setting the PS thresholds; their range follows it.

        Args:
            bits: 12 or 16.

        Raises:
            ValueError: if ``bits`` is not 12 or 16.
        """
        if bits not in (12, 16):
            raise ValueError('bits must be 12 or 16')
        self._set_bit(_REG_PS_CONF12, _PS_HD, bits == 16)
        self._ps_bits = bits

    def set_ps_duty(self, ratio):
        """Set the IRED on/off duty ratio to 1/ratio (PS_DUTY).

        Args:
            ratio: 160, 320, 640 or 1280 (VCNL4040: 40, 80, 160 or 320).

        Raises:
            ValueError: if ``ratio`` is not valid.
        """
        code = _index(self._PS_DUTY, ratio, _must_be('ratio', self._PS_DUTY))
        self._update(_REG_PS_CONF12, _PS_DUTY_MASK, code << 6)

    def set_ps_integration_time(self, t):
        """Set the PS integration time in units of T (PS_IT).

        Args:
            t: 1, 1.5, 2, 4, 8 or 9 (VCNL4040: 1, 1.5, 2, 2.5, 3, 3.5, 4 or 8).

        Raises:
            ValueError: if ``t`` is not valid.
        """
        code = _index(self._PS_IT, t, _must_be('t', self._PS_IT))
        self._update(_REG_PS_CONF12, _PS_IT_MASK, code << 1)

    def set_ps_persistence(self, count):
        """Set how many consecutive PS hits raise the interrupt (PS_PERS).

        Args:
            count: 1–4.

        Raises:
            ValueError: if ``count`` is out of range.
        """
        if not 1 <= count <= 4:
            raise ValueError('count must be 1-4')
        self._update(_REG_PS_CONF12, _PS_PERS_MASK, (count - 1) << 4)

    def set_ps_multi_pulse(self, count):
        """Set the number of IRED pulses per PS measurement (PS_MPS).

        Args:
            count: 1, 2, 4 or 8.

        Raises:
            ValueError: if ``count`` is not valid.
        """
        code = _index(_PS_MPS, count, 'count must be 1, 2, 4 or 8')
        self._update(_REG_PS_CONF3_MS, _PS_MPS_MASK, code << 5)

    def set_led_current(self, milliamperes):
        """Set the IRED pulse current (LED_I).

        Args:
            milliamperes: 50, 75, 100, 120, 140, 160, 180 or 200.

        Raises:
            ValueError: if ``milliamperes`` is not valid.
        """
        code = _index(_LED_MA, milliamperes,
                      'milliamperes must be 50, 75, 100, 120, 140, 160, 180 or 200')
        self._update(_REG_PS_CONF3_MS, _LED_I_MASK, code << 8)

    def set_ps_thresholds(self, low, high):
        """Set the PS interrupt window in counts.

        Args:
            low: PS_THDL (away), 0–65535 (0–4095 at 12 bit).
            high: PS_THDH (close), 0–65535 (0–4095 at 12 bit).

        Raises:
            ValueError: if a threshold exceeds the current PS resolution.
        """
        limit = (1 << self._ps_bits) - 1
        for value in (low, high):
            if not 0 <= value <= limit:
                raise ValueError('thresholds must be 0-%d' % limit)
        self._write_word(_REG_PS_THDL, low)
        self._write_word(_REG_PS_THDH, high)

    def get_ps_thresholds(self):
        """Read the PS interrupt window.

        Returns:
            tuple: (low, high) counts.
        """
        return (self._read_word(_REG_PS_THDL), self._read_word(_REG_PS_THDH))

    def set_ps_cancellation(self, level):
        """Set the PS cancellation level subtracted from every result (PS_CANC).

        Calibrate it with no target in front of the sensor.

        Args:
            level: 0–65535 counts.

        Raises:
            ValueError: if ``level`` is out of range.
        """
        if not 0 <= level <= 0xFFFF:
            raise ValueError('level must be 0-65535')
        self._write_word(_REG_PS_CANC, level)

    def set_ps_smart_persistence(self, on):
        """Enable or disable smart persistence (PS_SMART_PERS).

        Args:
            on: True enables it.
        """
        self._set_bit(_REG_PS_CONF3_MS, _PS_SMART_PERS, on)

    def set_ps_active_force(self, on):
        """Enable or disable active-force mode (PS_AF).

        In active-force mode the PS measures only on trigger_ps().

        Args:
            on: True enables it.
        """
        self._set_bit(_REG_PS_CONF3_MS, _PS_AF, on)

    def trigger_ps(self):
        """Trigger one PS measurement in active-force mode and read it.

        Writes PS_TRIG (self-clearing), waits for the cycle and reads PS_DATA.

        Returns:
            int: PS_DATA counts.
        """
        self._set_bit(_REG_PS_CONF3_MS, _PS_TRIG, True)
        self._sleep_ms(self._TRIGGER_WAIT_MS)
        return self._read_word(_REG_PS_DATA)

    def set_ps_logic_output(self, on):
        """Switch INT between interrupt and proximity logic output (PS_MS).

        In logic-output mode INT is low while a target is close (above
        PS_THDH) and high once it is away (below PS_THDL); it cannot signal
        ALS interrupts then.

        Args:
            on: True selects the logic-output mode.
        """
        self._set_bit(_REG_PS_CONF3_MS, self._PS_MS, on)
        self._logic_output = bool(on)

    # --- identity and status -------------------------------------------

    def device_id(self):
        """Read the ID register.

        Returns:
            int: ID word (VCNL4200: 0x1058, bits 11:8 hold the version code;
            VCNL4040: 0x0186).
        """
        return self._read_word(self._REG_ID)

    def status(self):
        """Read and clear the interrupt flags.

        Returns:
            int: INT_FLAG high byte (``SOURCE_*`` bits and the chip's ``FLAG_*``
            bits).
        """
        return self._read_word(self._REG_INT_FLAG) >> 8

    # --- interrupts ----------------------------------------------------

    def enable_interrupt(self, source):
        """Enable interrupt sources.

        Either ALS source sets ALS_INT_EN, which enables both; the PS
        sources set the PS_INT close/away bits.

        Args:
            source: OR of ``SOURCE_ALS_HIGH``, ``SOURCE_ALS_LOW``,
                ``SOURCE_PS_CLOSE`` and ``SOURCE_PS_AWAY``.

        Raises:
            ValueError: on unknown bits, or ALS sources in logic-output mode.
        """
        self._set_sources(source, True)

    def disable_interrupt(self, source):
        """Disable interrupt sources.

        Either ALS source clears ALS_INT_EN, which disables both.

        Args:
            source: OR of ``SOURCE_*`` constants.

        Raises:
            ValueError: on unknown bits.
        """
        self._set_sources(source, False)

    def _set_sources(self, source, on):
        if source == 0 or source & ~(_SOURCES_ALS | _SOURCES_PS):
            raise ValueError('source must be an OR of SOURCE_* constants')
        if on and source & _SOURCES_ALS and self._logic_output:
            raise ValueError('ALS interrupts are unavailable in logic-output mode')
        if source & _SOURCES_ALS:
            self._set_bit(_REG_ALS_CONF, _ALS_INT_EN, on)
        bits = 0
        if source & SOURCE_PS_CLOSE:
            bits |= _PS_INT_CLOSE
        if source & SOURCE_PS_AWAY:
            bits |= _PS_INT_AWAY
        if bits:
            self._update(_REG_PS_CONF12, bits, bits if on else 0)

    def poll_interrupt(self):
        """Read and clear INT_FLAG.

        Returns:
            int: Pending ``SOURCE_*`` / ``FLAG_*`` bits (0 if none).
        """
        return self.status()

    def on_interrupt(self, callback, int_pin=None):
        """Subscribe to INT (falling edge).

        ``callback(flags)`` receives the INT_FLAG byte as returned by
        ``poll_interrupt()``, which also clears it. With a pin the handler
        runs on the edge; without one a polling thread (Linux) calls
        ``poll_interrupt()`` every 100 ms.

        Args:
            callback: Callable(flags: int).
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
        flags = self.poll_interrupt()
        if flags and self._callback:
            self._callback(flags)

    def _poll_loop(self):
        while not self._poll_stop:
            flags = self.poll_interrupt()
            if flags and self._callback:
                self._callback(flags)
            time.sleep(_POLL_INTERVAL_MS / 1000.0)


class VCNL4200Full(_VCNL4x00Full):
    """VCNL4200 full interface — extends Minimal with the raw ALS and white
    channels, ALS integration time / persistence / thresholds, PS resolution,
    duty, integration time, persistence, multi-pulse, IRED current,
    thresholds, cancellation, sunlight cancellation and protection, smart
    persistence,
    active-force mode, logic-output mode, power control and interrupts.

    Args:
        connection: RegisterConnection (I²C) pointing at the device.
    """

    def set_als_interrupt_channel(self, white):
        """Select the channel that drives the ALS interrupt (ALS_INT_SWITCH).

        Args:
            white: True compares the white channel with the ALS thresholds,
                False the ALS channel.
        """
        self._set_bit(_REG_ALS_CONF, _ALS_INT_SWITCH, white)

    def set_ps_sunlight(self, cancel, double_immunity=False, capability_1_5x=False,
                        output_ff=False):
        """Configure sunlight cancellation and protection in one write.

        Args:
            cancel: PS_SC_EN — enable sunlight cancellation.
            double_immunity: PS_SC_ADV — 2 × typical sunlight immunity.
            capability_1_5x: PS_SP — 1.5 × typical sunlight capability.
            output_ff: PS_SPO — PS output 0xFF (instead of 0x00) while in
                sunlight protection.
        """
        bits = 0
        if cancel:
            bits |= _PS_SC_EN
        if double_immunity:
            bits |= _PS_SC_ADV
        if capability_1_5x:
            bits |= _PS_SP
        if output_ff:
            bits |= _PS_SPO
        self._update(_REG_PS_CONF3_MS, _PS_SUNLIGHT_MASK, bits)
