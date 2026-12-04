"""MLX90640 — 32 × 24 far-infrared thermal array (Melexis).

Factory-calibrated 768-pixel thermal camera (−40…+300 °C, 55° or 110° FOV)
over I²C (up to 1 MHz). The chip measures two chess-pattern subpages
alternately; the host reads the raw RAM words and computes every pixel
temperature itself from the EEPROM calibration data (datasheet section 11).
The same driver file is used on MicroPython, CircuitPython, and Linux hosts.

Register addresses are 16 bits (MSB first) and every register is a 16-bit
big-endian word; the connection must be created with ``reg_bytes=2``.

The calibration extraction and the temperature calculation are a port of
the Melexis reference library ``mlx90640-library``
(https://github.com/melexis/mlx90640-library, Apache License 2.0,
``functions/MLX90640_API.c`` at commit ``f6be7ca``), checked against the
worked example of datasheet section 11.2. Where the two differ the driver
follows the datasheet formulas: emissivity before the gradient (TGC)
compensation, the compensation pixel chosen by the pixel pattern, and the
range-specific recalculation only outside 0 °C…CT3. The EEPROM words are cached (832 words,
about 2 KB on MicroPython) and the per-pixel offset, sensitivity, Kta and Kv
are derived from them on the fly, so the driver needs no 768-entry float
tables.

Achievable refresh rate: each subpage transfers 1664 bytes; at 400 kHz that
takes about 40 ms, at 1 MHz about 17 ms, so 32 Hz needs 1 MHz and 64 Hz is
not sustainable in practice.
"""

import math
import time

from periph.connection.register import to_signed

I2C_ADDRESS = 0x33

_RAM_BASE = 0x0400
_RAM_WORDS = 832
_EE_BASE = 0x2400
_EE_WORDS = 832
_EE_LAST = 0x273F
_EE_I2C_ADDRESS = 0x240F
_REG_STATUS = 0x8000
_REG_CONTROL1 = 0x800D

_STAT_START = 0x0020
_STAT_NEW_DATA = 0x0008
_STAT_SUBPAGE = 0x0007

_CTRL_CHESS = 0x1000
_CTRL_RES_MASK = 0x0C00
_CTRL_RATE_MASK = 0x0380
_CTRL_SELECT_MASK = 0x0070
_CTRL_REPEAT = 0x0008
_CTRL_SUBPAGES = 0x0001

_PIXELS = 768
_ROWS = 24
_COLUMNS = 32
_CHUNK_WORDS = 32
_POLL_MS = 5
_STARTUP_MS = 80
_EEPROM_WRITE_MS = 5
_TA_SHIFT = 8.0
_NAN = float('nan')

_SUBPAGE_MODES = ('alternate', 'subpage0', 'subpage1')


def _delay_ms(ms):
    """Sleep for ``ms`` milliseconds (fractions allowed)."""
    if ms <= 0:
        return
    if hasattr(time, 'sleep_us'):
        time.sleep_us(int(ms * 1000))
    else:
        time.sleep(ms / 1000.0)


def _sbits(value, bits):
    """Interpret the low ``bits`` bits of ``value`` as two's complement."""
    value &= (1 << bits) - 1
    return value - (1 << bits) if value >= (1 << (bits - 1)) else value


def _root4(x):
    """Fourth root of ``x``; NaN for a negative argument."""
    return math.sqrt(math.sqrt(x)) if x >= 0 else _NAN


class MLX90640Error(OSError):
    """MLX90640 error: a timeout waiting for a new subpage."""


class MLX90640Minimal:
    """MLX90640 minimal interface — a complete 24 × 32 thermal image with one call.

    Default behaviour (baked into Minimal):
        - Chess reading pattern, 2 Hz per subpage, 18-bit ADC (the EEPROM
          defaults; control register 1 is not rewritten)
        - Emissivity 1.0, reflected temperature ``Ta − 8 °C``
        - Calibration data read once at construction

    Construction waits the start-up time (80 ms plus one refresh period) and
    reads the whole EEPROM (832 words).

    Args:
        connection: ``RegisterConnection`` (I²C, ``reg_bytes`` = 2) bound to
            the device (default address 0x33).
    """

    def __init__(self, connection):
        self._connection = connection
        self._emissivity = 1.0
        self._tr = None
        self._ta = None
        self._frame = None
        self._init_device()

    # ------------------------------------------------------------------ bus

    def _read_words(self, address, count):
        words = []
        while count > 0:
            n = min(count, _CHUNK_WORDS)
            data = self._connection.read_reg(address, 2 * n)
            words.extend((data[2 * i] << 8) | data[2 * i + 1] for i in range(n))
            address += n
            count -= n
        return words

    def _read_word(self, address):
        return self._read_words(address, 1)[0]

    def _write_word(self, address, value):
        self._connection.write_reg(address, bytes([(value >> 8) & 0xFF, value & 0xFF]))

    # ----------------------------------------------------------------- init

    def _period_ms(self):
        return 2000.0 / (1 << ((self._read_word(_REG_CONTROL1) & _CTRL_RATE_MASK) >> 7))

    def _init_device(self):
        _delay_ms(_STARTUP_MS + self._period_ms())
        self._ee = self._read_words(_EE_BASE, _EE_WORDS)
        self._extract()

    def _extract(self):
        """Restore the common calibration parameters (datasheet 11.1)."""
        ee = self._ee
        self._k_vdd = _sbits(ee[0x33] >> 8, 8) * 32
        self._vdd25 = ((ee[0x33] & 0xFF) - 256) * 32 - 8192
        self._kv_ptat = _sbits(ee[0x32] >> 10, 6) / 4096.0
        self._kt_ptat = _sbits(ee[0x32], 10) / 8.0
        self._v_ptat25 = to_signed(ee[0x31], 16)
        self._alpha_ptat = (ee[0x10] >> 12) / 4.0 + 8.0
        self._gain_ee = to_signed(ee[0x30], 16)
        self._tgc = _sbits(ee[0x3C], 8) / 32.0
        self._res_ee = (ee[0x38] >> 12) & 0x3
        self._ks_ta = _sbits(ee[0x3C] >> 8, 8) / 8192.0
        step = ((ee[0x3F] >> 12) & 0x3) * 10
        ct3 = ((ee[0x3F] >> 4) & 0xF) * step
        ct4 = ct3 + ((ee[0x3F] >> 8) & 0xF) * step
        self._ct = (-40.0, 0.0, float(ct3), float(ct4))
        ks_to_scale = float(1 << ((ee[0x3F] & 0xF) + 8))
        self._ks_to = (_sbits(ee[0x3D], 8) / ks_to_scale, _sbits(ee[0x3D] >> 8, 8) / ks_to_scale,
                       _sbits(ee[0x3E], 8) / ks_to_scale, _sbits(ee[0x3E] >> 8, 8) / ks_to_scale)
        k = self._ks_to
        self._alpha_corr = (1.0 / (1.0 + k[0] * 40.0), 1.0, 1.0 + k[1] * ct3,
                            (1.0 + k[1] * ct3) * (1.0 + k[2] * (ct4 - ct3)))
        # compensation pixel
        alpha_scale_cp = (ee[0x20] >> 12) + 27
        a0 = _sbits(ee[0x39], 10) / 2.0 ** alpha_scale_cp
        self._alpha_cp = (a0, a0 * (1.0 + _sbits(ee[0x39] >> 10, 6) / 128.0))
        off0 = _sbits(ee[0x3A], 10)
        self._offset_cp = (off0, off0 + _sbits(ee[0x3A] >> 10, 6))
        kta_scale1 = ((ee[0x38] >> 4) & 0xF) + 8
        kv_scale = (ee[0x38] >> 8) & 0xF
        self._kta_cp = _sbits(ee[0x3B], 8) / 2.0 ** kta_scale1
        self._kv_cp = _sbits(ee[0x3B] >> 8, 8) / 2.0 ** kv_scale
        # interleaved-mode correction
        self._cal_chess = not (ee[0x0A] & 0x0800)
        self._il_chess = (_sbits(ee[0x35], 6) / 16.0, _sbits(ee[0x35] >> 6, 5) / 2.0,
                          _sbits(ee[0x35] >> 11, 5) / 8.0)
        # per-pixel parameter sources
        self._occ_row = [_sbits(ee[0x12 + i // 4] >> (4 * (i % 4)), 4) for i in range(_ROWS)]
        self._occ_col = [_sbits(ee[0x18 + j // 4] >> (4 * (j % 4)), 4) for j in range(_COLUMNS)]
        self._acc_row = [_sbits(ee[0x22 + i // 4] >> (4 * (i % 4)), 4) for i in range(_ROWS)]
        self._acc_col = [_sbits(ee[0x28 + j // 4] >> (4 * (j % 4)), 4) for j in range(_COLUMNS)]
        self._occ_scales = ((ee[0x10] >> 8) & 0xF, (ee[0x10] >> 4) & 0xF, ee[0x10] & 0xF)
        self._acc_scales = ((ee[0x20] >> 8) & 0xF, (ee[0x20] >> 4) & 0xF, ee[0x20] & 0xF)
        self._offset_ref = to_signed(ee[0x11], 16)
        self._alpha_ref = ee[0x21]
        self._alpha_div = 2.0 ** ((ee[0x20] >> 12) + 30)
        self._kta_rc = (_sbits(ee[0x36] >> 8, 8), _sbits(ee[0x37] >> 8, 8), _sbits(ee[0x36], 8), _sbits(ee[0x37], 8))
        self._kta_scale1 = 2.0 ** kta_scale1
        self._kta_scale2 = ee[0x38] & 0xF
        self._kv_t = (_sbits(ee[0x34] >> 12, 4), _sbits(ee[0x34] >> 4, 4), _sbits(ee[0x34] >> 8, 4), _sbits(ee[0x34], 4))
        self._kv_scale = 2.0 ** kv_scale

    def _pixel_params(self, p):
        """Return ``(offset, alpha, kta, kv)`` of pixel index ``p`` (datasheet 11.1.3–11.1.6)."""
        w = self._ee[0x40 + p]
        i = p // _COLUMNS
        j = p % _COLUMNS
        rs, cs, rem = self._occ_scales
        offset = (self._offset_ref + (self._occ_row[i] << rs) + (self._occ_col[j] << cs)
                  + _sbits(w >> 10, 6) * (1 << rem))
        rs, cs, rem = self._acc_scales
        alpha = (self._alpha_ref + (self._acc_row[i] << rs) + (self._acc_col[j] << cs)
                 + _sbits(w >> 4, 6) * (1 << rem)) / self._alpha_div
        split = 2 * (i % 2) + (j % 2)
        kta = (self._kta_rc[split] + _sbits(w >> 1, 3) * (1 << self._kta_scale2)) / self._kta_scale1
        kv = self._kv_t[split] / self._kv_scale
        return offset, alpha, kta, kv

    # ---------------------------------------------------------- measurement

    def _wait_new_data(self):
        timeout = 3 * self._period_ms() + 100
        waited = 0
        while True:
            status = self._read_word(_REG_STATUS)
            if status & _STAT_NEW_DATA:
                return status
            if waited >= timeout:
                raise MLX90640Error('MLX90640 new-data timeout')
            _delay_ms(_POLL_MS)
            waited += _POLL_MS

    def _clear_new_data(self):
        status = self._read_word(_REG_STATUS)
        self._write_word(_REG_STATUS, status & ~(_STAT_NEW_DATA | _STAT_START) & 0xFFFF)

    def _acquire(self):
        """Wait for a subpage, read RAM and control register 1, clear ``new_data``."""
        status = self._wait_new_data()
        ram = [to_signed(w, 16) for w in self._read_words(_RAM_BASE, _RAM_WORDS)]
        self._clear_new_data()
        control = self._read_word(_REG_CONTROL1)
        return status & _STAT_SUBPAGE, ram, control

    def _vdd_ta(self, ram, control):
        res_corr = 2.0 ** self._res_ee / 2.0 ** ((control & _CTRL_RES_MASK) >> 10)
        vdd = (res_corr * ram[810] - self._vdd25) / self._k_vdd + 3.3
        ptat = ram[800]
        ptat_art = ptat / (ptat * self._alpha_ptat + ram[768]) * 262144.0
        ta = (ptat_art / (1.0 + self._kv_ptat * (vdd - 3.3)) - self._v_ptat25) / self._kt_ptat + 25.0
        return vdd, ta

    def _compute(self, subpage, ram, control, out):
        """Compute ``To`` of the pixels measured in ``subpage`` into ``out``; returns ``Ta``.

        Datasheet 11.2.2: supply voltage, ambient temperature, gain,
        offset/Ta/Vdd compensation, interleaved correction, emissivity,
        gradient (TGC) compensation, sensitivity normalisation and the
        Stefan–Boltzmann inversion with the extended-range correction.
        """
        vdd, ta = self._vdd_ta(ram, control)
        self._ta = ta
        dta = ta - 25.0
        dvdd = vdd - 3.3
        gain = self._gain_ee / ram[778]
        chess = bool(control & _CTRL_CHESS)
        same_mode = chess == self._cal_chess
        cp_scale = (1.0 + self._kta_cp * dta) * (1.0 + self._kv_cp * dvdd)
        cp = (ram[776] * gain - self._offset_cp[0] * cp_scale,
              ram[808] * gain - (self._offset_cp[1] + (0 if same_mode else self._il_chess[0])) * cp_scale)
        tr = ta - _TA_SHIFT if self._tr is None else self._tr
        ta4 = (ta + 273.15) ** 4
        tr4 = (tr + 273.15) ** 4
        eps = self._emissivity
        ta_tr = tr4 - (tr4 - ta4) / eps
        ks_ta = 1.0 + self._ks_ta * dta
        ks_to2 = self._ks_to[1]
        ct3 = self._ct[2]
        ct4 = self._ct[3]
        tgc = self._tgc
        for p in range(_PIXELS):
            il = (p // _COLUMNS) % 2
            pattern = (il ^ (p % 2)) if chess else il
            if pattern != subpage:
                continue
            if self._ee[0x40 + p] == 0:
                out[p] = _NAN
                continue
            offset, alpha, kta, kv = self._pixel_params(p)
            ir = ram[p] * gain - offset * (1.0 + kta * dta) * (1.0 + kv * dvdd)
            if not same_mode:
                conv = ((p + 2) // 4 - (p + 3) // 4 + (p + 1) // 4 - p // 4) * (1 - 2 * il)
                ir += self._il_chess[2] * (2 * il - 1) - self._il_chess[1] * conv
            ir = ir / eps - tgc * cp[pattern]
            a = (alpha - tgc * self._alpha_cp[pattern]) * ks_ta
            sx = ks_to2 * _root4(a * a * a * ir + a * a * a * a * ta_tr)
            to = _root4(ir / (a * (1.0 - ks_to2 * 273.15) + sx) + ta_tr) - 273.15
            if to < 0.0 or to >= ct3:
                r = 0 if to < 0.0 else (2 if to < ct4 else 3)
                to = _root4(ir / (a * self._alpha_corr[r] * (1.0 + self._ks_to[r] * (to - self._ct[r]))) + ta_tr) - 273.15
            out[p] = to
        return ta

    def _bad_pixel_correction(self, frame):
        """Hook for the Full class (Minimal leaves failed pixels as NaN)."""
        return frame

    def read_frame(self):
        """Read a complete thermal image (both subpages).

        Waits for two subpages (clearing ``new_data`` after each) and computes
        every pixel with the current emissivity and reflected temperature.

        Returns:
            list: 768 temperatures in °C, row-major (24 rows × 32 columns);
            failed pixels (EEPROM word 0x0000) are NaN.

        Raises:
            MLX90640Error: If no subpage arrives within three refresh periods.
        """
        frame = [_NAN] * _PIXELS
        for _ in range(2):
            subpage, ram, control = self._acquire()
            self._compute(subpage, ram, control, frame)
        frame = self._bad_pixel_correction(frame)
        self._frame = frame
        return frame

    def read_ambient(self):
        """Read the ambient (sensor) temperature from a new subpage.

        Returns:
            float: ``Ta`` in °C.

        Raises:
            MLX90640Error: If no subpage arrives within three refresh periods.
        """
        _, ram, control = self._acquire()
        self._ta = self._vdd_ta(ram, control)[1]
        return self._ta


class MLX90640Full(MLX90640Minimal):
    """MLX90640 full interface — subpages, rate, resolution, pattern, emissivity, bad pixels.

    Args:
        connection: ``RegisterConnection`` (I²C, ``reg_bytes`` = 2).
    """

    def __init__(self, connection):
        self._correct = False
        super().__init__(connection)

    def read_subpage(self):
        """Read and compute one subpage.

        Returns:
            tuple: ``(subpage, values)`` — the subpage number (0 or 1) and 768
            temperatures in °C of which only the pixels of that subpage are
            valid; the others are NaN.

        Raises:
            MLX90640Error: If no subpage arrives within three refresh periods.
        """
        values = [_NAN] * _PIXELS
        subpage, ram, control = self._acquire()
        self._compute(subpage, ram, control, values)
        return subpage, values

    def read_pixel(self, row, column):
        """Return one pixel of the latest frame (reads a frame if none was read yet).

        Args:
            row: Row 0–23.
            column: Column 0–31.

        Returns:
            float: Pixel temperature in °C (NaN for a failed pixel).

        Raises:
            ValueError: If ``row`` or ``column`` is out of range.
        """
        if not (0 <= row < _ROWS and 0 <= column < _COLUMNS):
            raise ValueError('row must be 0-23 and column 0-31')
        if self._frame is None:
            self.read_frame()
        return self._frame[row * _COLUMNS + column]

    def read_raw(self):
        """Read the RAM block without waiting for new data.

        Returns:
            list: 832 signed 16-bit words (``0x0400``–``0x073F``).
        """
        return [to_signed(w, 16) for w in self._read_words(_RAM_BASE, _RAM_WORDS)]

    def data_ready(self):
        """Report whether a new subpage is available (``new_data``).

        Returns:
            bool: True when ``new_data`` is set.
        """
        return bool(self._read_word(_REG_STATUS) & _STAT_NEW_DATA)

    def clear_data_ready(self):
        """Clear ``new_data`` in the status register."""
        self._clear_new_data()

    def _update_control(self, mask, value):
        control = self._read_word(_REG_CONTROL1)
        self._write_word(_REG_CONTROL1, (control & ~mask & 0xFFFF) | value)

    def set_refresh_rate(self, hertz):
        """Set the subpage refresh rate (``refresh_rate`` bits of control register 1).

        Args:
            hertz: 0.5, 1, 2, 4, 8, 16, 32 or 64.

        Raises:
            ValueError: If ``hertz`` is not a supported rate.
        """
        code = None
        for c in range(8):
            if abs(0.5 * (1 << c) - hertz) < 1e-6:
                code = c
        if code is None:
            raise ValueError('refresh rate must be 0.5, 1, 2, 4, 8, 16, 32 or 64 Hz')
        self._update_control(_CTRL_RATE_MASK, code << 7)

    def get_refresh_rate(self):
        """Read the subpage refresh rate.

        Returns:
            float: Refresh rate in Hz (0.5–64).
        """
        return 0.5 * (1 << ((self._read_word(_REG_CONTROL1) & _CTRL_RATE_MASK) >> 7))

    def set_resolution(self, bits):
        """Set the ADC resolution (the driver corrects for it in the calculation).

        Args:
            bits: 16, 17, 18 or 19.

        Raises:
            ValueError: If ``bits`` is outside 16–19.
        """
        if bits not in (16, 17, 18, 19):
            raise ValueError('resolution must be 16-19 bits')
        self._update_control(_CTRL_RES_MASK, (bits - 16) << 10)

    def get_resolution(self):
        """Read the ADC resolution.

        Returns:
            int: Resolution in bits (16–19).
        """
        return 16 + ((self._read_word(_REG_CONTROL1) & _CTRL_RES_MASK) >> 10)

    def set_chess_mode(self, chess):
        """Select the reading pattern.

        Args:
            chess: True for the chess pattern (factory calibration), False for
                the interleaved (TV) mode, which applies the interleaved offset
                correction and degrades accuracy.
        """
        self._update_control(_CTRL_CHESS, _CTRL_CHESS if chess else 0)

    def set_subpage_mode(self, mode):
        """Select which subpages are measured.

        Args:
            mode: ``'alternate'`` (toggle 0/1, default), ``'subpage0'`` or
                ``'subpage1'`` (repeat only that subpage).

        Raises:
            ValueError: If ``mode`` is unknown.
        """
        if mode not in _SUBPAGE_MODES:
            raise ValueError("mode must be 'alternate', 'subpage0' or 'subpage1'")
        value = _CTRL_SUBPAGES
        if mode != 'alternate':
            value |= _CTRL_REPEAT | ((1 if mode == 'subpage1' else 0) << 4)
        self._update_control(_CTRL_SUBPAGES | _CTRL_REPEAT | _CTRL_SELECT_MASK, value)

    def set_emissivity(self, epsilon):
        """Set the emissivity used in the temperature calculation (driver-side).

        Args:
            epsilon: Emissivity, 0.1–1.0.

        Raises:
            ValueError: If ``epsilon`` is outside 0.1–1.0.
        """
        if not 0.1 <= epsilon <= 1.0:
            raise ValueError('emissivity must be 0.1-1.0')
        self._emissivity = float(epsilon)

    def get_emissivity(self):
        """Return the emissivity used in the temperature calculation.

        Returns:
            float: Emissivity, 0.1–1.0.
        """
        return self._emissivity

    def set_reflected_temperature(self, celsius):
        """Set the reflected temperature ``Tr``.

        Args:
            celsius: ``Tr`` in °C, or None for ``Ta − 8 °C`` (the default).
        """
        self._tr = None if celsius is None else float(celsius)

    def step_measurement(self):
        """Start a measurement in step mode (sets ``start_of_measurement``)."""
        status = self._read_word(_REG_STATUS)
        self._write_word(_REG_STATUS, (status | _STAT_START) & ~_STAT_NEW_DATA & 0xFFFF)

    def bad_pixels(self):
        """List the failed and outlier pixels from the EEPROM.

        Returns:
            list: Frame indices (``row * 32 + column``, 0–767) whose EEPROM
            word is 0x0000 (failed) or has the outlier flag set.
        """
        return [p for p in range(_PIXELS) if self._ee[0x40 + p] == 0 or self._ee[0x40 + p] & 1]

    def correct_bad_pixels(self, on):
        """Enable the bad-pixel correction in ``read_frame``.

        Failed and outlier pixels are replaced by the mean of their valid
        horizontal and vertical neighbours.

        Args:
            on: True to enable, False to disable (default).
        """
        self._correct = bool(on)

    def _bad_pixel_correction(self, frame):
        if not self._correct:
            return frame
        bad = self.bad_pixels()
        fixed = list(frame)
        for p in bad:
            i, j = p // _COLUMNS, p % _COLUMNS
            total = 0.0
            n = 0
            for di, dj in ((-1, 0), (1, 0), (0, -1), (0, 1)):
                r, c = i + di, j + dj
                q = r * _COLUMNS + c
                if 0 <= r < _ROWS and 0 <= c < _COLUMNS and q not in bad and frame[q] == frame[q]:
                    total += frame[q]
                    n += 1
            fixed[p] = total / n if n else _NAN
        return fixed

    def set_i2c_address(self, address, allow_eeprom_write=False):
        """Program a new I²C address into the EEPROM (effective after a power cycle).

        Erases the cell (writes 0x0000), waits 5 ms, writes the new value and
        waits 5 ms. The EEPROM allows only about 10 write cycles.

        Args:
            address: New 7-bit address, 0x01–0x7F.
            allow_eeprom_write: Must be True; guards against accidental EEPROM writes.

        Raises:
            ValueError: If ``address`` is outside 0x01–0x7F.
            RuntimeError: If ``allow_eeprom_write`` is not True.
        """
        if not 0x01 <= address <= 0x7F:
            raise ValueError('address must be 0x01-0x7F')
        if not allow_eeprom_write:
            raise RuntimeError('set_i2c_address writes the EEPROM; pass allow_eeprom_write=True')
        old = self._read_word(_EE_I2C_ADDRESS)
        self._write_word(_EE_I2C_ADDRESS, 0x0000)
        _delay_ms(_EEPROM_WRITE_MS)
        self._write_word(_EE_I2C_ADDRESS, (old & 0xFF00) | address)
        _delay_ms(_EEPROM_WRITE_MS)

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
            address: 16-bit register address (not 0x2400–0x273F).
            value: 16-bit value.

        Raises:
            ValueError: If ``address`` is in the EEPROM region or ``value`` is not 16 bit.
        """
        if _EE_BASE <= address <= _EE_LAST:
            raise ValueError('write_register refuses the EEPROM region 0x2400-0x273F')
        if not 0 <= value <= 0xFFFF:
            raise ValueError('value must be 0-0xFFFF')
        self._write_word(address, value)
