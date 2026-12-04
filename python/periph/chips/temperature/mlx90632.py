"""MLX90632 — far-infrared (FIR) thermometer (Melexis).

Miniature factory-calibrated contactless thermometer: object temperature
(−20…+85 °C standard, ±0.2 °C in 35–42 °C on the medical version) and the
sensor (ambient) temperature over I²C (up to 1 MHz). Raw 16-bit RAM words
are converted with the factory calibration constants from the EEPROM: the
ambient temperature from a second-order polynomial, the object temperature
from a Stefan–Boltzmann equation solved iteratively. The same driver file is
used on MicroPython, CircuitPython, and Linux hosts.

Register addresses are 16 bits (MSB first) and every register is a 16-bit
big-endian word; the connection must be created with ``reg_bytes=2``.
32-bit calibration constants are stored low word first.
"""

import time

from periph.connection.register import to_signed

I2C_ADDRESS = 0x3A

# EEPROM words.
_EE_ID0 = 0x2405
_EE_PRODUCT_CODE = 0x2409
_EE_P_R = 0x240C
_EE_P_G = 0x240E
_EE_P_T = 0x2410
_EE_P_O = 0x2412
_EE_EA = 0x2424
_EE_EB = 0x2426
_EE_FA = 0x2428
_EE_FB = 0x242A
_EE_GA = 0x242C
_EE_GB = 0x242E
_EE_KA = 0x242F
_EE_HA = 0x2481
_EE_HB = 0x2482
_EE_MEAS_1 = 0x24E1
_EE_MEAS_2 = 0x24E2
_EE_FIRST = 0x2400
_EE_LAST = 0x24FF

# Registers.
_REG_CONTROL = 0x3001
_REG_I2C_CMD = 0x3005
_REG_STATUS = 0x3FFF
_RAM_BASE = 0x4000  # RAM_1; RAM_n is at _RAM_BASE + n - 1

_CMD_RESET = 0x0006
_CMD_EE_UNLOCK = 0x554C

_STAT_NEW_DATA = 0x0001
_STAT_BROWN_OUT = 0x0100
_STAT_EEPROM_BUSY = 0x0200

_CTRL_MODE_MASK = 0x0006
_CTRL_SOC = 0x0008
_CTRL_MEAS_MASK = 0x01F0
_MEAS_MEDICAL = 0x00
_MEAS_EXTENDED = 0x11

_MODES = {'halt': 0, 'sleep_step': 1, 'step': 2, 'continuous': 3}

_REFRESH_MASK = 0x0700

_NEW_DATA_TIMEOUT_MS = 7000
_EEPROM_TIMEOUT_MS = 500
_POLL_MS = 2
_ITERATIONS = 3


def _delay_ms(ms):
    """Sleep for ``ms`` milliseconds (fractions allowed)."""
    if ms <= 0:
        return
    if hasattr(time, 'sleep_us'):
        time.sleep_us(int(ms * 1000))
    else:
        time.sleep(ms / 1000.0)


class MLX90632Error(OSError):
    """MLX90632 error: a timeout waiting for the EEPROM or a new measurement."""


class MLX90632Minimal:
    """MLX90632 minimal interface — object and ambient temperature with one call.

    Default behaviour (baked into Minimal):
        - Continuous mode, medical/standard measurement table (chip default, not rewritten)
        - Refresh rate from the EEPROM (not rewritten)
        - Emissivity 1.0
        - Calibration constants read once at construction

    Construction waits for the EEPROM copy (``eeprom_busy`` = 0), reads the
    calibration constants and sets ``brown_out``.

    Args:
        connection: ``RegisterConnection`` (I²C, ``reg_bytes`` = 2) bound to
            the device (0x3A, or 0x3B with ADDR high).

    Raises:
        MLX90632Error: If the EEPROM stays busy for 500 ms.
    """

    def __init__(self, connection):
        self._connection = connection
        self._emissivity = 1.0
        self._init_device()

    # ------------------------------------------------------------------ bus

    def _read_words(self, address, count):
        data = self._connection.read_reg(address, 2 * count)
        return [(data[2 * i] << 8) | data[2 * i + 1] for i in range(count)]

    def _read_word(self, address):
        return self._read_words(address, 1)[0]

    def _write_word(self, address, value):
        self._connection.write_reg(address, bytes([(value >> 8) & 0xFF, value & 0xFF]))

    def _read_s16(self, address):
        return to_signed(self._read_word(address), 16)

    def _read_s32(self, address):
        lo, hi = self._read_words(address, 2)
        return to_signed((hi << 16) | lo, 32)

    # ----------------------------------------------------------------- init

    def _wait_eeprom(self):
        waited = 0
        while self._read_word(_REG_STATUS) & _STAT_EEPROM_BUSY:
            if waited >= _EEPROM_TIMEOUT_MS:
                raise MLX90632Error('MLX90632 EEPROM busy timeout')
            _delay_ms(1)
            waited += 1

    def _init_device(self):
        self._wait_eeprom()
        self._p_r = self._read_s32(_EE_P_R) / 2.0 ** 8
        self._p_g = self._read_s32(_EE_P_G) / 2.0 ** 20
        self._p_t = self._read_s32(_EE_P_T) / 2.0 ** 44
        self._p_o = self._read_s32(_EE_P_O) / 2.0 ** 8
        self._ea = self._read_s32(_EE_EA) / 2.0 ** 16
        self._eb = self._read_s32(_EE_EB) / 2.0 ** 8
        self._fa = self._read_s32(_EE_FA) / 2.0 ** 46
        self._fb = self._read_s32(_EE_FB) / 2.0 ** 36
        self._ga = self._read_s32(_EE_GA) / 2.0 ** 36
        self._gb = self._read_s16(_EE_GB) / 2.0 ** 10
        self._ka = self._read_s16(_EE_KA) / 2.0 ** 10
        self._ha = self._read_s16(_EE_HA) / 2.0 ** 14
        self._hb = self._read_s16(_EE_HB) / 2.0 ** 10
        status = self._read_word(_REG_STATUS)
        self._write_word(_REG_STATUS, (status | _STAT_BROWN_OUT) & ~_STAT_NEW_DATA & 0xFFFF)
        control = self._read_word(_REG_CONTROL)
        self._extended = ((control & _CTRL_MEAS_MASK) >> 4) == _MEAS_EXTENDED

    # ---------------------------------------------------------- measurement

    def _wait_new_data(self):
        waited = 0
        while not self._read_word(_REG_STATUS) & _STAT_NEW_DATA:
            if waited >= _NEW_DATA_TIMEOUT_MS:
                raise MLX90632Error('MLX90632 new-data timeout')
            _delay_ms(_POLL_MS)
            waited += _POLL_MS

    def _ram(self):
        if self._extended:
            return [to_signed(w, 16) for w in self._read_words(_RAM_BASE + 51, 9)]  # RAM_52..RAM_60
        return [to_signed(w, 16) for w in self._read_words(_RAM_BASE + 3, 6)]       # RAM_4..RAM_9

    def _clear_new_data(self):
        status = self._read_word(_REG_STATUS)
        self._write_word(_REG_STATUS, status & ~_STAT_NEW_DATA & 0xFFFF)

    def _acquire(self):
        """Wait for new data, read cycle_position and RAM, clear new_data."""
        self._wait_new_data()
        position = (self._read_word(_REG_STATUS) >> 2) & 0x1F
        ram = self._ram()
        self._clear_new_data()
        return position, ram

    def _compute(self, position, ram):
        """Convert one RAM set to ``(object_c, ambient_c)``."""
        if self._extended:
            r52, r53, r54, r55, r56, r57, r58, r59, _ = ram
            amb_raw, ref_raw = r54, r57
            s = (r52 - r53 - r55 + r56) / 2.0 + r58 + r59
            fa = self._fa / 2.0
        else:
            r4, r5, r6, r7, r8, r9 = ram
            amb_raw, ref_raw = r6, r9
            s = (r7 + r8) / 2.0 if position == 2 else (r4 + r5) / 2.0
            fa = self._fa
        vr_ta = ref_raw + self._gb * (amb_raw / 12.0)
        amb = ((amb_raw / 12.0) / vr_ta) * 2.0 ** 19
        d = amb - self._p_r
        ambient_c = self._p_o + d / self._p_g + self._p_t * d * d
        vr_to = ref_raw + self._ka * (amb_raw / 12.0)
        sto = ((s / 12.0) / vr_to) * 2.0 ** 19
        ta_dut = (amb - self._eb) / self._ea + 25.0
        ta_k4 = (ta_dut + 273.15) ** 4
        to = 25.0
        for _ in range(_ITERATIONS):
            alpha = self._emissivity * fa * self._ha * (1.0 + self._ga * (to - 25.0) + self._fb * (ta_dut - 25.0))
            to = (sto / alpha + ta_k4) ** 0.25 - 273.15 - self._hb
        return to, ambient_c

    def read(self):
        """Read the object and ambient temperature.

        Waits for ``new_data``, reads ``cycle_position`` and the RAM words,
        clears ``new_data`` and converts.

        Returns:
            tuple: ``(object_c, ambient_c)`` in °C.

        Raises:
            MLX90632Error: If no new data arrives within 7 s.
        """
        return self._compute(*self._acquire())


class MLX90632Full(MLX90632Minimal):
    """MLX90632 full interface — modes, step measurements, emissivity, refresh rate, IDs, reset.

    Args:
        connection: ``RegisterConnection`` (I²C, ``reg_bytes`` = 2).

    Raises:
        MLX90632Error: If the EEPROM stays busy for 500 ms.
    """

    def read_object(self):
        """Read the object temperature (reads the full RAM set).

        Returns:
            float: Object temperature in °C.
        """
        return self.read()[0]

    def read_ambient(self):
        """Read the sensor (ambient) temperature (reads the full RAM set).

        Returns:
            float: Ambient temperature in °C.
        """
        return self.read()[1]

    def read_raw(self):
        """Read the current raw RAM words without waiting for new data.

        Returns:
            list: RAM_4–RAM_9 (medical/standard) or RAM_52–RAM_60 (extended
            range) as signed 16-bit integers.
        """
        return self._ram()

    def new_data(self):
        """Report whether a new measurement is available (``REG_STATUS.new_data``).

        Returns:
            bool: True when new data is ready.
        """
        return bool(self._read_word(_REG_STATUS) & _STAT_NEW_DATA)

    def clear_new_data(self):
        """Clear ``REG_STATUS.new_data`` (read-modify-write of the status word)."""
        self._clear_new_data()

    def cycle_position(self):
        """Read the table position of the latest measurement (``REG_STATUS[6:2]``).

        Returns:
            int: Cycle position (1 or 2 for the medical/standard table).
        """
        return (self._read_word(_REG_STATUS) >> 2) & 0x1F

    def set_emissivity(self, epsilon):
        """Set the emissivity used in the object formula (driver-side, not stored in the chip).

        Args:
            epsilon: Emissivity, 0.1–1.0.

        Raises:
            ValueError: If ``epsilon`` is outside 0.1–1.0.
        """
        if not 0.1 <= epsilon <= 1.0:
            raise ValueError('emissivity must be 0.1-1.0')
        self._emissivity = float(epsilon)

    def get_emissivity(self):
        """Return the emissivity used in the object formula.

        Returns:
            float: Emissivity, 0.1–1.0.
        """
        return self._emissivity

    def set_mode(self, mode):
        """Set the operating mode (``REG_CONTROL.mode``).

        Args:
            mode: ``'halt'``, ``'sleep_step'``, ``'step'`` or ``'continuous'``.

        Raises:
            ValueError: If ``mode`` is unknown.
        """
        if mode not in _MODES:
            raise ValueError("mode must be 'halt', 'sleep_step', 'step' or 'continuous'")
        control = self._read_word(_REG_CONTROL)
        self._write_word(_REG_CONTROL, (control & ~_CTRL_MODE_MASK & 0xFFFF) | (_MODES[mode] << 1))

    def measure_once(self):
        """Run a measurement in a step mode and return the result.

        Triggers two measurements (``soc``), each awaited through ``new_data``,
        so both halves of the measurement table are fresh, then converts.

        Returns:
            tuple: ``(object_c, ambient_c)`` in °C.

        Raises:
            MLX90632Error: If no new data arrives within 7 s.
        """
        result = None
        for _ in range(2):
            self._clear_new_data()
            control = self._read_word(_REG_CONTROL)
            self._write_word(_REG_CONTROL, control | _CTRL_SOC)
            result = self._acquire()
        return self._compute(*result)

    def set_measurement_type(self, extended):
        """Switch between the medical/standard and the extended-range measurement.

        Datasheet routine: addressed reset, wait, set ``mode`` = halt and
        ``meas_select``, then restore the previous mode. Extended range exists
        only on the medical version. Lasts until the next reset.

        Args:
            extended: True for the extended range, False for medical/standard.
        """
        mode = self._read_word(_REG_CONTROL) & _CTRL_MODE_MASK
        self._write_word(_REG_I2C_CMD, _CMD_RESET)
        _delay_ms(1)
        self._init_device()
        meas = _MEAS_EXTENDED if extended else _MEAS_MEDICAL
        control = self._read_word(_REG_CONTROL) & ~(_CTRL_MODE_MASK | _CTRL_MEAS_MASK) & 0xFFFF
        self._write_word(_REG_CONTROL, control | (meas << 4))
        control = self._read_word(_REG_CONTROL)
        self._write_word(_REG_CONTROL, (control & ~_CTRL_MODE_MASK & 0xFFFF) | mode)
        self._extended = bool(extended)

    def _write_eeprom(self, address, value):
        self._write_word(_REG_I2C_CMD, _CMD_EE_UNLOCK)
        self._write_word(address, 0x0000)
        self._wait_eeprom()
        self._write_word(_REG_I2C_CMD, _CMD_EE_UNLOCK)
        self._write_word(address, value)
        self._wait_eeprom()

    def set_refresh_rate(self, hertz, allow_eeprom_write=False):
        """Set the medical/standard refresh rate in ``EE_MEAS_1``/``EE_MEAS_2`` (EEPROM).

        The EEPROM has a limited number of write cycles: words that already
        hold the rate are not rewritten. The device is halted during the
        write and the previous mode is restored.

        Args:
            hertz: 0.5, 1, 2, 4, 8, 16, 32 or 64.
            allow_eeprom_write: Must be True; guards against accidental EEPROM writes.

        Raises:
            ValueError: If ``hertz`` is not a supported rate.
            RuntimeError: If ``allow_eeprom_write`` is not True.
            MLX90632Error: If the EEPROM stays busy for 500 ms.
        """
        code = None
        for c in range(8):
            if abs(0.5 * (1 << c) - hertz) < 1e-6:
                code = c
        if code is None:
            raise ValueError('refresh rate must be 0.5, 1, 2, 4, 8, 16, 32 or 64 Hz')
        if not allow_eeprom_write:
            raise RuntimeError('set_refresh_rate writes the EEPROM; pass allow_eeprom_write=True')
        control = self._read_word(_REG_CONTROL)
        self._write_word(_REG_CONTROL, control & ~_CTRL_MODE_MASK & 0xFFFF)
        try:
            for address in (_EE_MEAS_1, _EE_MEAS_2):
                old = self._read_word(address)
                new = (old & ~_REFRESH_MASK & 0xFFFF) | (code << 8)
                if new != old:
                    self._write_eeprom(address, new)
        finally:
            self._write_word(_REG_CONTROL, control)

    def get_refresh_rate(self):
        """Read the medical/standard refresh rate from ``EE_MEAS_1``.

        Returns:
            float: Refresh rate in Hz (0.5–64).
        """
        return 0.5 * (1 << ((self._read_word(_EE_MEAS_1) & _REFRESH_MASK) >> 8))

    def product_code(self):
        """Read ``EE_PRODUCT_CODE`` (sensor version and field of view).

        Returns:
            int: Product code (16 bit).
        """
        return self._read_word(_EE_PRODUCT_CODE)

    def chip_id(self):
        """Read the unique chip ID.

        Returns:
            tuple: ``(id0, id1, id2)``, three 16-bit words.
        """
        return tuple(self._read_words(_EE_ID0, 3))

    def soft_reset(self):
        """Addressed reset (``0x3005`` ← ``0x0006``), wait, then re-initialise.

        The measurement type and mode return to their EEPROM defaults.

        Raises:
            MLX90632Error: If the EEPROM stays busy for 500 ms.
        """
        self._write_word(_REG_I2C_CMD, _CMD_RESET)
        _delay_ms(1)
        self._init_device()

    def read_register(self, address):
        """Read a raw 16-bit word (diagnostics).

        Args:
            address: 16-bit register address.

        Returns:
            int: Register value (unsigned 16 bit).
        """
        return self._read_word(address)

    def write_register(self, address, value):
        """Write a raw 16-bit word (diagnostics); the EEPROM region is refused.

        Args:
            address: 16-bit register address (not 0x2400–0x24FF).
            value: 16-bit value.

        Raises:
            ValueError: If ``address`` is in the EEPROM region or ``value`` is not 16 bit.
        """
        if _EE_FIRST <= address <= _EE_LAST:
            raise ValueError('write_register refuses the EEPROM region 0x2400-0x24FF')
        if not 0 <= value <= 0xFFFF:
            raise ValueError('value must be 0-0xFFFF')
        self._write_word(address, value)
