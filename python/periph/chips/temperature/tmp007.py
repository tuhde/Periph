"""TMP007 — contactless infrared thermopile temperature sensor (Texas Instruments).

Measures the thermopile voltage and its own die temperature and computes the
object temperature on chip with factory calibration coefficients. Object and
die temperature are 14-bit values with 0.03125 °C/LSB (range ±256 °C), the
conversion rate/averaging is selectable (0.26–4 s per result), and four
temperature limits drive an open-drain, active-low ALERT pin (interrupt or
comparator mode). Eight addresses (0x40–0x47) via ADR1/ADR0.
The same driver file is used on MicroPython, CircuitPython, and Linux hosts.

All registers are 16-bit big-endian words behind a one-byte pointer.

Args:
    connection: RegisterConnection (I²C) pointing at the device
        (0x40–0x47, per the board's ADR1/ADR0 strapping).
"""

import time

from periph.connection.register import to_signed

try:
    import threading as _threading
    _LINUX = True
except ImportError:
    _LINUX = False


I2C_ADDRESS = 0x40

_REG_SENSOR_VOLTAGE = 0x00
_REG_TDIE = 0x01
_REG_CONFIG = 0x02
_REG_TOBJ = 0x03
_REG_STATUS = 0x04
_REG_STATUS_MASK = 0x05
_REG_TOBJ_HIGH = 0x06
_REG_TOBJ_LOW = 0x07
_REG_TDIE_HIGH = 0x08
_REG_TDIE_LOW = 0x09
_REG_DEVICE_ID = 0x1F

_DEVICE_ID = 0x0078

_TEMP_LSB = 0.03125
_VOLTAGE_LSB = 156.25e-9
_LIMIT_LSB = 0.5

_CONFIG_RST = 0x8000
_CONFIG_MOD = 0x1000
_CONFIG_CR_SHIFT = 9
_CONFIG_CR_MASK = 0x0E00
_CONFIG_TC = 0x0040
_CONFIG_COMP = 0x0020

_STATUS_CRTF = 0x4000
_STATUS_ALRTEN = 0x8000
_SOURCE_MASK = 0x7F00

# Seconds per result for CR = 0..7.
_CONVERSION_TIMES = (0.26, 0.51, 1.01, 2.01, 4.01, 1.0, 4.0, 4.0)

# Wait for the first conversion at most this long (longest rate plus margin).
_READY_TIMEOUT = 4.5

# Coefficient registers: name -> (register, LSB, signed, shift, bits).
_COEFFICIENTS = (
    ('S0', 0x0A, 4.5475e-18, False, 0, 16),
    ('A1', 0x0B, 3.815e-06, True, 0, 16),
    ('A2', 0x0C, 5.96e-08, True, 0, 16),
    ('B0', 0x0D, 1.5625e-07, True, 0, 16),
    ('B1', 0x0E, 6.1035e-10, True, 0, 16),
    ('B2', 0x0F, 9.5367e-12, True, 0, 16),
    ('C2', 0x10, 4.768e-02, True, 4, 12),
    ('TC0', 0x11, 5e-06, True, 0, 16),
    ('TC1', 0x12, 3.125e-02, True, 0, 16),
)


class TMP007Minimal:
    """TMP007 infrared temperature sensor — minimal interface.

    Reads the object and die temperature with the factory calibration. The
    constructor verifies the device ID and leaves the power-on configuration
    untouched (conversion on, transient correction on, ALERT enabled with no
    flag enabled).

    The first temperature read after construction waits for the first
    conversion (up to the conversion time of the configured rate).

    Args:
        connection: RegisterConnection (I²C) pointing at the device.

    Raises:
        RuntimeError: If the device ID register does not read 0x0078.
    """

    def __init__(self, connection):
        self._connection = connection
        self._ready = False
        if self._read_word(_REG_DEVICE_ID) != _DEVICE_ID:
            raise RuntimeError('TMP007: unexpected device ID')

    def _read_word(self, reg):
        data = self._connection.read_reg(reg, 2)
        return (data[0] << 8) | data[1]

    def _write_word(self, reg, value):
        self._connection.write_reg(reg, bytes([(value >> 8) & 0xFF, value & 0xFF]))

    def _wait_ready(self):
        # After power-up, reset or a CONFIG write the first result appears
        # after one conversion time; STATUS[CRTF] flags it.
        if self._ready:
            return
        deadline = time.time() + _READY_TIMEOUT
        while not self._read_word(_REG_STATUS) & _STATUS_CRTF:
            if time.time() > deadline:
                break
            time.sleep(0.01)
        self._ready = True

    def object_temperature(self):
        """Read the object temperature.

        Waits for the first conversion on the first call. The chip computes
        the value from the thermopile voltage, the die temperature and its
        calibration coefficients.

        Returns:
            float: Object temperature in °C (0.03125 °C resolution).

        Raises:
            RuntimeError: If the result is flagged invalid (``nDV``).
        """
        self._wait_ready()
        word = self._read_word(_REG_TOBJ)
        if word & 0x0001:
            raise RuntimeError('TMP007: object temperature invalid (nDV)')
        return (to_signed(word, 16) >> 2) * _TEMP_LSB

    def die_temperature(self):
        """Read the die (sensor package) temperature.

        Returns:
            float: Die temperature in °C (0.03125 °C resolution).
        """
        self._wait_ready()
        return (to_signed(self._read_word(_REG_TDIE), 16) >> 2) * _TEMP_LSB


class TMP007Full(TMP007Minimal):
    """TMP007 full interface — extends Minimal with the conversion rate,
    transient correction, power-down and reset, the raw counts and the
    thermopile voltage, status flags, the four temperature limits, the
    alert mode, the (volatile) calibration coefficients and the ALERT
    interrupt API.

    Every configuration change is a read-modify-write on the chip's CONFIG
    or STATUS_MASK register, so unrelated bits are preserved. The
    nonvolatile memory store command is deliberately not supported.

    Args:
        connection: RegisterConnection (I²C) pointing at the device.
    """

    SOURCE_CONVERSION_READY = 0x4000
    SOURCE_OBJECT_HIGH = 0x2000
    SOURCE_OBJECT_LOW = 0x1000
    SOURCE_DIE_HIGH = 0x0800
    SOURCE_DIE_LOW = 0x0400
    SOURCE_DATA_INVALID = 0x0200
    SOURCE_MEMORY_CORRUPT = 0x0100

    def __init__(self, connection):
        super().__init__(connection)
        self._callback = None
        self._int_pin_used = None
        self._poll_stop = False
        self._poll_thread = None

    def _update_config(self, clear, setbits):
        # Any CONFIG write restarts the conversion.
        value = (self._read_word(_REG_CONFIG) & ~(clear | _CONFIG_RST)) | setbits
        self._write_word(_REG_CONFIG, value)
        self._ready = False

    def set_conversion_rate(self, rate):
        """Set the conversion rate / averaging (``CR``) and restart the conversion.

        Args:
            rate: 0..7 — 0: 1 average 0.26 s, 1: 2 avg 0.51 s, 2: 4 avg 1.01 s
                (default), 3: 8 avg 2.01 s, 4: 16 avg 4.01 s, 5: 1 avg per
                1 s, 6: 2 avg per 4 s, 7: 4 avg per 4 s.

        Raises:
            ValueError: If rate is not 0–7.
        """
        if rate < 0 or rate > 7:
            raise ValueError('rate must be 0..7')
        self._update_config(_CONFIG_CR_MASK, rate << _CONFIG_CR_SHIFT)

    def conversion_time(self):
        """Seconds per result for the configured conversion rate.

        Returns:
            float: 0.26 / 0.51 / 1.01 / 2.01 / 4.01 / 1.0 / 4.0 / 4.0 s.
        """
        return _CONVERSION_TIMES[(self._read_word(_REG_CONFIG) & _CONFIG_CR_MASK) >> _CONFIG_CR_SHIFT]

    def set_transient_correction(self, enable):
        """Enable or disable the transient correction and output filter (``TC``).

        Args:
            enable: True to enable (default), False to disable.
        """
        self._update_config(_CONFIG_TC, _CONFIG_TC if enable else 0)

    def power_down(self):
        """Enter power-down (``MOD`` = 0); the registers keep their values."""
        self._update_config(_CONFIG_MOD, 0)

    def power_up(self):
        """Resume conversions (``MOD`` = 1); the first result follows after one
        conversion time."""
        self._update_config(0, _CONFIG_MOD)

    def reset(self):
        """Software reset (``RST``): restores the power-on registers from
        memory, then re-checks the device ID.

        Raises:
            RuntimeError: If the device ID is wrong after the reset.
        """
        self._write_word(_REG_CONFIG, _CONFIG_RST)
        time.sleep(0.05)
        self._ready = False
        if self._read_word(_REG_DEVICE_ID) != _DEVICE_ID:
            raise RuntimeError('TMP007: unexpected device ID')

    def sensor_voltage(self):
        """Read the thermopile voltage.

        Returns:
            float: Sensor voltage in V (156.25 nV/LSB, ±5.12 mV).
        """
        return to_signed(self._read_word(_REG_SENSOR_VOLTAGE), 16) * _VOLTAGE_LSB

    def object_temperature_raw(self):
        """Read the raw object temperature count.

        Returns:
            int: Signed 14-bit count (0.03125 °C/LSB).
        """
        return to_signed(self._read_word(_REG_TOBJ), 16) >> 2

    def die_temperature_raw(self):
        """Read the raw die temperature count.

        Returns:
            int: Signed 14-bit count (0.03125 °C/LSB).
        """
        return to_signed(self._read_word(_REG_TDIE), 16) >> 2

    def data_ready(self):
        """Report a finished conversion (``CRTF``); reading ``STATUS`` clears it.

        Returns:
            bool: True if a new result is available.
        """
        return bool(self._read_word(_REG_STATUS) & _STATUS_CRTF)

    def data_valid(self):
        """Report whether the object temperature is valid (``TOBJ`` bit 0, ``nDV``).

        Returns:
            bool: True if the last object temperature is valid.
        """
        return not self._read_word(_REG_TOBJ) & 0x0001

    def read_status(self):
        """Read the ``STATUS`` register (clears latched interrupt-mode flags).

        Returns:
            int: Register value (flags ALRTF, CRTF, OHF, OLF, LHF, LLF, nDVF,
            MCRPT, DOF in bits 15..7).
        """
        return self._read_word(_REG_STATUS)

    @staticmethod
    def _encode_limit(celsius):
        if celsius < -256.0:
            celsius = -256.0
        elif celsius > 255.5:
            celsius = 255.5
        if celsius >= 0:
            counts = int(celsius / _LIMIT_LSB + 0.5)
        else:
            counts = -int(-celsius / _LIMIT_LSB + 0.5)
        return (counts & 0x3FF) << 6

    def _get_limit(self, reg):
        return (to_signed(self._read_word(reg), 16) >> 6) * _LIMIT_LSB

    def set_object_limits(self, low, high):
        """Set the object temperature limits (``OLF`` / ``OHF`` sources).

        Args:
            low: Low limit in °C.
            high: High limit in °C. Both are rounded to 0.5 °C and clamped to
                −256…+255.5 °C.
        """
        self._write_word(_REG_TOBJ_LOW, self._encode_limit(low))
        self._write_word(_REG_TOBJ_HIGH, self._encode_limit(high))

    def get_object_limits(self):
        """Read the object temperature limits.

        Returns:
            tuple: (low, high) in °C.
        """
        return (self._get_limit(_REG_TOBJ_LOW), self._get_limit(_REG_TOBJ_HIGH))

    def set_die_limits(self, low, high):
        """Set the die temperature limits (``LLF`` / ``LHF`` sources).

        Args:
            low: Low limit in °C.
            high: High limit in °C. Both are rounded to 0.5 °C and clamped to
                −256…+255.5 °C.
        """
        self._write_word(_REG_TDIE_LOW, self._encode_limit(low))
        self._write_word(_REG_TDIE_HIGH, self._encode_limit(high))

    def get_die_limits(self):
        """Read the die temperature limits.

        Returns:
            tuple: (low, high) in °C.
        """
        return (self._get_limit(_REG_TDIE_LOW), self._get_limit(_REG_TDIE_HIGH))

    def set_alert_mode(self, comparator):
        """Select the alert mode (``INT/COMP``).

        In interrupt mode the flags latch until ``STATUS`` is read; in
        comparator mode they follow the condition (the low limit is the
        hysteresis of the high limit) and ``OLF``/``LLF`` read 0.

        Args:
            comparator: True for comparator mode, False for interrupt mode.
        """
        self._update_config(_CONFIG_COMP, _CONFIG_COMP if comparator else 0)

    def device_id(self):
        """Read the device ID register.

        Returns:
            int: 0x0078.
        """
        return self._read_word(_REG_DEVICE_ID)

    def get_coefficients(self):
        """Read the calibration coefficients.

        Returns:
            dict: Floats keyed ``S0, A1, A2, B0, B1, B2, C2, TC0, TC1``.
        """
        result = {}
        for name, reg, lsb, signed, shift, bits in _COEFFICIENTS:
            word = self._read_word(reg) >> shift
            result[name] = (to_signed(word, bits) if signed else word) * lsb
        return result

    def set_coefficients(self, **coeffs):
        """Write calibration coefficients to the volatile registers.

        The values are lost at reset; the nonvolatile store command is
        deliberately not supported.

        Args:
            **coeffs: Any of ``S0, A1, A2, B0, B1, B2, C2, TC0, TC1`` as floats.

        Raises:
            ValueError: On an unknown coefficient name.
        """
        table = {name: (reg, lsb, signed, shift, bits) for name, reg, lsb, signed, shift, bits in _COEFFICIENTS}
        for name in coeffs:
            if name not in table:
                raise ValueError('unknown coefficient ' + name)
        for name, value in coeffs.items():
            reg, lsb, signed, shift, bits = table[name]
            counts = int(round(value / lsb))
            lo = -(1 << (bits - 1)) if signed else 0
            hi = (1 << (bits - 1)) - 1 if signed else (1 << bits) - 1
            counts = max(lo, min(hi, counts))
            self._write_word(reg, ((counts & ((1 << bits) - 1)) << shift) & 0xFFFF)

    # --- Interrupt API ----------------------------------------------------

    def _check_source(self, source):
        if source <= 0 or source & ~_SOURCE_MASK:
            raise ValueError('source must be a combination of SOURCE_* constants')

    def enable_interrupt(self, source):
        """Enable interrupt sources in ``STATUS_MASK`` and the ALERT pin (``ALRTEN``).

        Args:
            source: One or more ``SOURCE_*`` constants (bit-or combination).

        Raises:
            ValueError: If source contains other bits.
        """
        self._check_source(source)
        mask = self._read_word(_REG_STATUS_MASK)
        self._write_word(_REG_STATUS_MASK, mask | _STATUS_ALRTEN | source)

    def disable_interrupt(self, source):
        """Disable interrupt sources in ``STATUS_MASK``.

        Args:
            source: One or more ``SOURCE_*`` constants (bit-or combination).

        Raises:
            ValueError: If source contains other bits.
        """
        self._check_source(source)
        mask = self._read_word(_REG_STATUS_MASK)
        self._write_word(_REG_STATUS_MASK, mask & ~source)

    def poll_interrupt(self):
        """Read ``STATUS`` (clears latched interrupt-mode flags).

        Returns:
            int: The ``STATUS`` word; test it against the ``SOURCE_*`` masks.
        """
        return self._read_word(_REG_STATUS)

    def on_interrupt(self, callback, int_pin=None):
        """Subscribe to ALERT events.

        Enable the wanted sources first with enable_interrupt(). If
        ``int_pin`` is given it is wired directly (falling edge, the ALERT
        pin is active low); otherwise ``connection.int_pin`` is used, or a
        polling thread on Linux that reports an enabled flag once per
        conversion time.

        Args:
            callback: Callable(status: int) receiving the ``STATUS`` word.
            int_pin: Optional InputPin for this call, overriding connection.int_pin.
        """
        self._callback = callback
        pin = int_pin if int_pin is not None else getattr(self._connection, 'int_pin', None)
        self._int_pin_used = pin
        if pin is not None:
            from periph.connection.input_pin import InputPin
            pin.on_edge(self._int_handler, InputPin.FALLING)
        elif _LINUX:
            self._poll_stop = False
            self._poll_thread = _threading.Thread(target=self._poll_loop, daemon=True)
            self._poll_thread.start()

    def off_interrupt(self):
        """Unsubscribe and stop delivery."""
        if self._int_pin_used is not None:
            self._int_pin_used.off_edge(self._int_handler)
            self._int_pin_used = None
        elif _LINUX:
            self._poll_stop = True
        self._callback = None

    def _int_handler(self):
        status = self.poll_interrupt()
        if self._callback:
            self._callback(status)

    def _poll_loop(self):
        while not self._poll_stop:
            status = self.poll_interrupt()
            if status & self._read_word(_REG_STATUS_MASK) & _SOURCE_MASK and self._callback:
                self._callback(status)
            time.sleep(self.conversion_time())
