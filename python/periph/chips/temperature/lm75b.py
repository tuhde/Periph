"""LM75B — digital temperature sensor and thermal watchdog (NXP).

Band-gap sensor with an 11-bit delta-sigma ADC: 0.125 °C resolution,
±2 °C accuracy (−25…+100 °C), one conversion every 100 ms. The result is
compared with the overtemperature threshold ``Tos`` (default 80 °C) and the
hysteresis ``Thyst`` (default 75 °C) to drive the open-drain OS output.
Eight addresses (0x48–0x4F) via A2/A1/A0. Register-compatible with the LM75.
The same driver file is used on MicroPython, CircuitPython, and Linux hosts.

Registers are addressed through a 1-byte pointer; ``Temp``, ``Thyst`` and
``Tos`` are 16-bit big-endian words, ``Conf`` is a single byte.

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

_TEMP_LSB = 0.125
_LIMIT_LSB = 0.5

# Threshold range in °C (datasheet operating range).
_LIMIT_MIN = -55.0
_LIMIT_MAX = 125.0

_FAULT_QUEUES = (1, 2, 4, 6)


def _decode_raw(word):
    """Signed 11-bit Temp count from the 16-bit register word (D10…D0 in bits 15:5)."""
    return to_signed(word >> 5, 11)


class LM75BMinimal:
    """LM75B digital temperature sensor — minimal interface.

    Reads the temperature. No bus access at construction: the power-on
    default (normal mode, one conversion every 100 ms) already serves the
    primary use case.

    Default configuration (chip power-on state, not written):
        - normal mode (not shutdown)
        - OS comparator mode, active low, fault queue 1
        - ``Tos`` 80 °C, ``Thyst`` 75 °C

    Args:
        connection: RegisterConnection (I²C) pointing at the device.
    """

    _REG_TEMP  = 0x00
    _REG_CONF  = 0x01
    _REG_THYST = 0x02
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

        Decodes the 11-bit two's-complement ``Temp`` value (0.125 °C per LSB).

        Returns:
            float: Temperature in °C.
        """
        return _decode_raw(self._read_word(self._REG_TEMP)) * _TEMP_LSB


class LM75BFull(LM75BMinimal):
    """LM75B full interface — extends Minimal with the raw count, the ``Conf``
    register, the ``Tos``/``Thyst`` thresholds, fault queue, OS polarity and
    mode, shutdown/wake and the OS interrupt API.

    Construction reads ``Conf`` once to initialise a shadow copy; every
    configuration change is a read-modify-write on that shadow, so unrelated
    bits are preserved.

    Args:
        connection: RegisterConnection (I²C) pointing at the device.
    """

    # Conf (0x01) bits.
    _CONF_SHUTDOWN = 0x01
    _CONF_OS_COMP_INT = 0x02
    _CONF_OS_POL = 0x04
    _CONF_OS_F_QUE_SHIFT = 3
    _CONF_OS_F_QUE_MASK = 0x18
    _CONF_WRITABLE = 0x1F

    def __init__(self, connection):
        super().__init__(connection)
        self._conf = self._connection.read_reg(self._REG_CONF, 1)[0] & self._CONF_WRITABLE
        self._os_active = False
        self._callback = None
        self._int_pin_used = None
        self._poll_stop = False
        self._poll_thread = None

    def _update_conf(self, clear, setbits):
        self.write_config((self._conf & ~clear) | setbits)

    def read_raw(self):
        """Read the raw signed temperature count.

        Returns:
            int: Signed 11-bit count; the temperature is ``count * 0.125`` °C.
        """
        return _decode_raw(self._read_word(self._REG_TEMP))

    def read_config(self):
        """Read the ``Conf`` register and refresh the shadow copy.

        Returns:
            int: Register value (reset value 0x00).
        """
        value = self._connection.read_reg(self._REG_CONF, 1)[0]
        self._conf = value & self._CONF_WRITABLE
        return value

    def write_config(self, value):
        """Write the ``Conf`` register.

        The reserved bits 7:5 are forced to 0.

        Args:
            value: Register value (OS_F_QUE, OS_POL, OS_COMP_INT, SHUTDOWN).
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
        return (counts & 0x1FF) << 7

    def _get_limit(self, reg):
        return to_signed(self._read_word(reg) >> 7, 9) * _LIMIT_LSB

    def set_tos(self, celsius):
        """Set the overtemperature shutdown threshold ``Tos`` (reset 80 °C).

        Args:
            celsius: Threshold in °C, rounded to 0.5 °C and clamped to
                −55…+125 °C.
        """
        self._write_word(self._REG_TOS, self._encode_limit(celsius))

    def get_tos(self):
        """Read the overtemperature shutdown threshold ``Tos``.

        Returns:
            float: Threshold in °C.
        """
        return self._get_limit(self._REG_TOS)

    def set_thyst(self, celsius):
        """Set the hysteresis threshold ``Thyst`` (reset 75 °C).

        Args:
            celsius: Threshold in °C, rounded to 0.5 °C and clamped to
                −55…+125 °C.
        """
        self._write_word(self._REG_THYST, self._encode_limit(celsius))

    def get_thyst(self):
        """Read the hysteresis threshold ``Thyst``.

        Returns:
            float: Threshold in °C.
        """
        return self._get_limit(self._REG_THYST)

    def set_fault_queue(self, count):
        """Set the number of consecutive faults that activate OS (``OS_F_QUE``).

        Args:
            count: 1, 2, 4 or 6 conversions (100 ms each).

        Raises:
            ValueError: If count is not one of the supported values.
        """
        if count not in _FAULT_QUEUES:
            raise ValueError('count must be 1, 2, 4 or 6')
        code = _FAULT_QUEUES.index(count)
        self._update_conf(self._CONF_OS_F_QUE_MASK, code << self._CONF_OS_F_QUE_SHIFT)

    def set_os_polarity(self, active_high):
        """Set the OS output polarity (``OS_POL``).

        Args:
            active_high: True for active high, False for active low (default).
        """
        self._update_conf(self._CONF_OS_POL, self._CONF_OS_POL if active_high else 0)

    def set_os_mode(self, interrupt):
        """Select the OS output mode (``OS_COMP_INT``).

        Args:
            interrupt: True for interrupt mode, False for comparator mode (default).
        """
        self._update_conf(self._CONF_OS_COMP_INT, self._CONF_OS_COMP_INT if interrupt else 0)

    def shutdown(self):
        """Enter shutdown mode (``SHUTDOWN`` = 1); also resets an interrupt-mode OS output."""
        self._update_conf(0, self._CONF_SHUTDOWN)

    def wake(self):
        """Return to normal mode (``SHUTDOWN`` = 0); the next result is ready after ≤ 100 ms."""
        self._update_conf(self._CONF_SHUTDOWN, 0)

    def is_shutdown(self):
        """Report whether the device is in shutdown mode.

        Returns:
            bool: True if ``Conf`` bit 0 (``SHUTDOWN``) is set.
        """
        return bool(self.read_config() & self._CONF_SHUTDOWN)

    # --- Interrupt API ----------------------------------------------------

    def poll_interrupt(self):
        """Read the temperature and update the driver's OS model.

        Reads ``Temp`` (which also resets an interrupt-mode OS output), then
        ``Tos`` and ``Thyst``. The model becomes active when the temperature
        exceeds ``Tos`` and inactive again when it falls to or below
        ``Thyst``; the fault queue is not modelled.

        Returns:
            bool: True while the modelled OS state is active.
        """
        temperature = self.read_temperature()
        if temperature > self.get_tos():
            self._os_active = True
        elif temperature <= self.get_thyst():
            self._os_active = False
        return self._os_active

    def on_interrupt(self, callback, int_pin=None):
        """Subscribe to OS events.

        Delivery: if int_pin is given, it is wired directly. Otherwise falls
        back to connection.int_pin, or a 1 s polling thread on Linux if
        neither is available. With a pin, the callback runs on every active
        OS edge (the direction follows ``OS_POL``); the polling fallback calls
        it while poll_interrupt() reports an active OS state.

        Args:
            callback: Callable(temperature_c: float).
            int_pin: Optional InputPin for this call, overriding connection.int_pin.
        """
        self._callback = callback
        pin = int_pin if int_pin is not None else getattr(self._connection, 'int_pin', None)
        self._int_pin_used = pin
        if pin is not None:
            from periph.connection.input_pin import InputPin
            active_high = self._conf & self._CONF_OS_POL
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
            time.sleep(1)
