"""STDS75 — digital temperature sensor and thermal watchdog (STMicroelectronics).

Selectable 9–12-bit resolution (0.5 °C down to 0.0625 °C, default 9 bit),
±2 °C accuracy (−25…+100 °C), continuous conversion (150 ms at 9 bit up to
1200 ms at 12 bit). The result is compared with the over-temperature limit
``TOS`` (default 80 °C) and the hysteresis ``THYS`` (default 75 °C) to drive
the open-drain OS/INT output. Eight addresses (0x48–0x4F) via A2/A1/A0.
LM75/DS75-compatible.
The same driver file is used on MicroPython, CircuitPython, and Linux hosts.

Registers are addressed through a 1-byte pointer; ``TEMP``, ``THYS`` and
``TOS`` are 16-bit big-endian words, ``CONF`` is a single byte.

Args:
    connection: RegisterConnection (I²C) pointing at the device
        (0x48–0x4F, per the board's A2/A1/A0 strapping).
"""

import time

from periph.connection.register import to_signed

try:
    import threading as _threading
    _LINUX = True
except ImportError:
    _LINUX = False


I2C_ADDRESS = 0x48

_TEMP_LSB = 1.0 / 256
_LIMIT_LSB = 0.0625

# Threshold range in °C (datasheet operating range).
_LIMIT_MIN = -55.0
_LIMIT_MAX = 125.0

_FAULT_TOLERANCES = (1, 2, 4, 6)

# Conversion time (datasheet maximum, seconds) per resolution of 9..12 bit.
_CONVERSION_TIMES = (0.15, 0.3, 0.6, 1.2)


def _decode_raw(word):
    """Signed 16-bit TEMP register value (unused low bits read 0)."""
    return to_signed(word, 16)


class STDS75Minimal:
    """STDS75 digital temperature sensor — minimal interface.

    Reads the temperature. No bus access at construction: the power-on
    default (9-bit, continuous conversion) already serves the primary use
    case.

    Default configuration (chip power-on state, not written):
        - 9-bit resolution (0.5 °C), continuous conversion
        - comparator mode, active low, fault tolerance 1
        - ``TOS`` 80 °C, ``THYS`` 75 °C

    Args:
        connection: RegisterConnection (I²C) pointing at the device.
    """

    _REG_TEMP  = 0x00
    _REG_CONF  = 0x01
    _REG_THYS  = 0x02
    _REG_TOS   = 0x03

    def __init__(self, connection):
        self._connection = connection

    def _read_word(self, reg):
        data = self._connection.read_reg(reg, 2)
        return (data[0] << 8) | data[1]

    def _write_word(self, reg, value):
        self._connection.write_reg(reg, bytes([(value >> 8) & 0xFF, value & 0xFF]))

    def read_temperature(self):
        """Read the temperature.

        Decodes the two's-complement ``TEMP`` word (raw / 256); the
        LSB size follows the resolution (0.5 °C at the default 9 bit).

        Returns:
            float: Temperature in °C.
        """
        return _decode_raw(self._read_word(self._REG_TEMP)) * _TEMP_LSB


class STDS75Full(STDS75Minimal):
    """STDS75 full interface — extends Minimal with the raw count, the ``CONF``
    register, resolution, the ``TOS``/``THYS`` limits, fault tolerance,
    polarity, thermostat mode, shutdown/wake and the OS/INT interrupt API.

    Construction reads ``CONF`` once to initialise a shadow copy; every
    configuration change is a read-modify-write on that shadow, so unrelated
    bits are preserved.

    Args:
        connection: RegisterConnection (I²C) pointing at the device.
    """

    # CONF (0x01) bits.
    _CONF_SD = 0x01
    _CONF_M = 0x02
    _CONF_POL = 0x04
    _CONF_FT_SHIFT = 3
    _CONF_FT_MASK = 0x18
    _CONF_RC_SHIFT = 5
    _CONF_RC_MASK = 0x60
    _CONF_WRITABLE = 0x7F

    def __init__(self, connection):
        super().__init__(connection)
        self._conf = self._connection.read_reg(self._REG_CONF, 1)[0] & self._CONF_WRITABLE
        self._alert_active = False
        self._callback = None
        self._int_pin_used = None
        self._poll_stop = False
        self._poll_thread = None

    def _update_conf(self, clear, setbits):
        self.write_config((self._conf & ~clear) | setbits)

    def read_raw(self):
        """Read the raw signed temperature count.

        Returns:
            int: Signed 16-bit register value; the temperature is
            ``raw / 256`` °C.
        """
        return _decode_raw(self._read_word(self._REG_TEMP))

    def read_config(self):
        """Read the ``CONF`` register and refresh the shadow copy.

        Returns:
            int: Register value (reset value 0x00).
        """
        value = self._connection.read_reg(self._REG_CONF, 1)[0]
        self._conf = value & self._CONF_WRITABLE
        return value

    def write_config(self, value):
        """Write the ``CONF`` register.

        The reserved bit 7 is forced to 0.

        Args:
            value: Register value (RC, FT, POL, M, SD).
        """
        self._conf = value & self._CONF_WRITABLE
        self._connection.write_reg(self._REG_CONF, bytes([self._conf]))

    @staticmethod
    def _encode_limit(celsius):
        if celsius < _LIMIT_MIN:
            celsius = _LIMIT_MIN
        elif celsius > _LIMIT_MAX:
            celsius = _LIMIT_MAX
        if celsius >= 0:
            counts = int(celsius / _LIMIT_LSB + 0.5)
        else:
            counts = -int(-celsius / _LIMIT_LSB + 0.5)
        return (counts & 0xFFF) << 4

    def _get_limit(self, reg):
        return to_signed(self._read_word(reg) >> 4, 12) * _LIMIT_LSB

    def set_tos(self, celsius):
        """Set the over-temperature limit ``TOS`` (reset 80 °C).

        Args:
            celsius: Limit in °C, rounded to 0.0625 °C and clamped to
                −55…+125 °C.
        """
        self._write_word(self._REG_TOS, self._encode_limit(celsius))

    def get_tos(self):
        """Read the over-temperature limit ``TOS``.

        Returns:
            float: Limit in °C.
        """
        return self._get_limit(self._REG_TOS)

    def set_thys(self, celsius):
        """Set the hysteresis limit ``THYS`` (reset 75 °C).

        Args:
            celsius: Limit in °C, rounded to 0.0625 °C and clamped to
                −55…+125 °C.
        """
        self._write_word(self._REG_THYS, self._encode_limit(celsius))

    def get_thys(self):
        """Read the hysteresis limit ``THYS``.

        Returns:
            float: Limit in °C.
        """
        return self._get_limit(self._REG_THYS)

    def set_resolution(self, bits):
        """Set the temperature resolution (``RC1:RC0``).

        The conversion time follows the setting; see conversion_time().

        Args:
            bits: 9, 10, 11 or 12 (LSB 0.5 / 0.25 / 0.125 / 0.0625 °C).

        Raises:
            ValueError: If bits is not 9–12.
        """
        if bits < 9 or bits > 12:
            raise ValueError('bits must be 9..12')
        self._update_conf(self._CONF_RC_MASK, (bits - 9) << self._CONF_RC_SHIFT)

    def get_resolution(self):
        """Read the configured resolution.

        Returns:
            int: Resolution in bits (9–12).
        """
        return 9 + ((self.read_config() & self._CONF_RC_MASK) >> self._CONF_RC_SHIFT)

    def conversion_time(self):
        """Conversion time for the configured resolution (datasheet maximum).

        Uses the shadow of ``CONF``; no bus access.

        Returns:
            float: 0.15 / 0.3 / 0.6 / 1.2 s for 9 / 10 / 11 / 12 bit.
        """
        return _CONVERSION_TIMES[(self._conf & self._CONF_RC_MASK) >> self._CONF_RC_SHIFT]

    def set_fault_tolerance(self, count):
        """Set the number of consecutive faults that activate OS/INT (``FT1:FT0``).

        Args:
            count: 1, 2, 4 or 6 conversions.

        Raises:
            ValueError: If count is not one of the supported values.
        """
        if count not in _FAULT_TOLERANCES:
            raise ValueError('count must be 1, 2, 4 or 6')
        code = _FAULT_TOLERANCES.index(count)
        self._update_conf(self._CONF_FT_MASK, code << self._CONF_FT_SHIFT)

    def set_polarity(self, active_high):
        """Set the OS/INT output polarity (``POL``).

        Args:
            active_high: True for active high, False for active low (default).
        """
        self._update_conf(self._CONF_POL, self._CONF_POL if active_high else 0)

    def set_thermostat_mode(self, interrupt):
        """Select the thermostat mode (``M``).

        Args:
            interrupt: True for interrupt mode, False for comparator mode (default).
        """
        self._update_conf(self._CONF_M, self._CONF_M if interrupt else 0)

    def shutdown(self):
        """Enter shutdown mode (``SD`` = 1); also clears an interrupt-mode alert."""
        self._update_conf(0, self._CONF_SD)

    def wake(self):
        """Return to continuous conversion (``SD`` = 0); the first result is
        available after one conversion time."""
        self._update_conf(self._CONF_SD, 0)

    def is_shutdown(self):
        """Report whether the device is in shutdown mode.

        Returns:
            bool: True if ``CONF`` bit 0 (``SD``) is set.
        """
        return bool(self.read_config() & self._CONF_SD)

    # --- Interrupt API ----------------------------------------------------

    def poll_interrupt(self):
        """Read the temperature and update the driver's alert model.

        Reads ``TEMP`` (which also clears an interrupt-mode alert), then
        ``TOS`` and ``THYS``. The model becomes active when the temperature
        exceeds ``TOS`` and inactive again when it falls to or below
        ``THYS``; the fault tolerance is not modelled.

        Returns:
            bool: True while the modelled alert state is active.
        """
        temperature = self.read_temperature()
        if temperature > self.get_tos():
            self._alert_active = True
        elif temperature <= self.get_thys():
            self._alert_active = False
        return self._alert_active

    def on_interrupt(self, callback, int_pin=None):
        """Subscribe to OS/INT events.

        Delivery: if int_pin is given, it is wired directly. Otherwise falls
        back to connection.int_pin, or a polling thread on Linux (one
        conversion time per poll) if neither is available. With a pin, the
        callback runs on every active OS/INT edge (the direction follows ``POL``); the polling fallback calls
        it while poll_interrupt() reports an active alert state.

        Args:
            callback: Callable(temperature_c: float).
            int_pin: Optional InputPin for this call, overriding connection.int_pin.
        """
        self._callback = callback
        pin = int_pin if int_pin is not None else getattr(self._connection, 'int_pin', None)
        self._int_pin_used = pin
        if pin is not None:
            from periph.connection.input_pin import InputPin
            active_high = self._conf & self._CONF_POL
            pin.on_edge(self._int_handler, InputPin.RISING if active_high else InputPin.FALLING)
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
        temperature = self.read_temperature()
        if self._callback:
            self._callback(temperature)

    def _poll_loop(self):
        while not self._poll_stop:
            if self.poll_interrupt() and self._callback:
                self._callback(self.read_temperature())
            time.sleep(self.conversion_time())
