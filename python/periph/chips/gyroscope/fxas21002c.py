import math
import time

from periph.connection.register import to_signed


_REG_STATUS       = 0x00
_REG_OUT_X_MSB    = 0x01
_REG_DR_STATUS    = 0x07
_REG_F_STATUS     = 0x08
_REG_F_SETUP      = 0x09
_REG_F_EVENT      = 0x0A
_REG_INT_SRC_FLAG = 0x0B
_REG_WHO_AM_I     = 0x0C
_REG_CTRL_REG0    = 0x0D
_REG_RT_CFG       = 0x0E
_REG_RT_SRC       = 0x0F
_REG_RT_THS       = 0x10
_REG_RT_COUNT     = 0x11
_REG_TEMP         = 0x12
_REG_CTRL_REG1    = 0x13
_REG_CTRL_REG2    = 0x14
_REG_CTRL_REG3    = 0x15

_WHO_AM_I_VALUE = 0xD7

_CTRL_REG0_DEFAULT = 0x03   # FS = 11 (+-250 dps), BW = 00, HPF off
_CTRL_REG1_DEFAULT = 0x0C   # DR = 011 (100 Hz), STANDBY
_MODE_MASK = 0x03           # CTRL_REG1 ACTIVE | READY
_ACTIVE = 0x02
_READY = 0x01

# Base sensitivity in mdps/LSB by full scale (dps); doubled when FS_DOUBLE = 1.
_SENSITIVITY_MDPS = {
    250:  7.8125,
    500:  15.625,
    1000: 31.25,
    2000: 62.5,
}
_FS_CODE = {250: 3, 500: 2, 1000: 1, 2000: 0}
_ODR_CODE = {800: 0, 400: 1, 200: 2, 100: 3, 50: 4, 25: 5, 12.5: 6}

_DPS_TO_RAD = math.pi / 180.0


def _int16(msb, lsb):
    return to_signed((msb << 8) | lsb, 16)


class FXAS21002CMinimal:
    """FXAS21002C three-axis MEMS gyroscope — minimal interface.

    Provides angular rate readings on the X, Y and Z axes with no
    configuration beyond the connection. I²C address is 0x20 (SA0 = GND) or
    0x21 (SA0 = VDDIO). SPI uses mode 0.

    Default configuration (baked in at construction):
        - ±250 dps full scale (sensitivity 7.8125 mdps/LSB)
        - 100 Hz ODR, LPF bandwidth code 0 (32 Hz), HPF off
        - FIFO off, no interrupts
        - Active mode after a 1/ODR + 60 ms (70 ms) start-up wait

    Args:
        connection: RegisterConnection (I²C, SMBus, or SPI) pointing at the
            device. For SPI, construct it with the read bit ``0x80`` and no
            multi-byte bit (the register address auto-increments).

    Raises:
        ValueError: If ``WHO_AM_I`` does not read 0xD7.
    """

    def __init__(self, connection):
        self._connection = connection
        who = self._connection.read_reg(_REG_WHO_AM_I, 1)[0]
        if who != _WHO_AM_I_VALUE:
            raise ValueError(
                'FXAS21002C not found: WHO_AM_I expected 0xD7, got 0x{:02X}'.format(who))
        self._full_scale = 250
        self._double = False
        self._odr = 100
        # CTRL_REG0/1 may only change in Standby: write the defaults there,
        # then switch to Active.
        self._connection.write_reg(_REG_CTRL_REG0, _CTRL_REG0_DEFAULT)
        self._connection.write_reg(_REG_CTRL_REG1, _CTRL_REG1_DEFAULT)
        self._connection.write_reg(_REG_CTRL_REG1, _CTRL_REG1_DEFAULT | _ACTIVE)
        time.sleep(0.070)

    def _sensitivity(self):
        sens = _SENSITIVITY_MDPS[self._full_scale]
        return sens * 2 if self._double else sens

    def _read_raw(self):
        data = self._connection.read_reg(_REG_OUT_X_MSB, 6)
        return (_int16(data[0], data[1]), _int16(data[2], data[3]), _int16(data[4], data[5]))

    def gyro(self):
        """Read angular rate on all three axes as a single burst transaction.

        Burst-reads OUT_X_MSB through OUT_Z_LSB (registers 0x01-0x06, 6 bytes,
        big-endian), unpacks the three signed 16-bit values, and converts
        them to rad/s using the current full-scale sensitivity.

        Returns:
            tuple: ``(x_rad_s, y_rad_s, z_rad_s)`` angular rates.
        """
        scale = self._sensitivity() * 1e-3 * _DPS_TO_RAD
        x, y, z = self._read_raw()
        return (x * scale, y * scale, z * scale)


class FXAS21002CSource:
    """Interrupt source masks reported by ``poll_interrupt`` (``INT_SRC_FLAG`` bits)."""

    SOURCE_DATA_READY     = 0x01
    SOURCE_RATE_THRESHOLD = 0x02
    SOURCE_FIFO           = 0x04


# CTRL_REG2 (enable bit, route-to-INT1 bit) per interrupt source.
_SOURCE_BITS = {
    FXAS21002CSource.SOURCE_DATA_READY:     (0x04, 0x08),
    FXAS21002CSource.SOURCE_RATE_THRESHOLD: (0x10, 0x20),
    FXAS21002CSource.SOURCE_FIFO:           (0x40, 0x80),
}


class FXAS21002CFull(FXAS21002CMinimal):
    """FXAS21002C full interface — extends FXAS21002CMinimal with ODR / full
    scale / filter configuration, power modes, temperature, self-test, FIFO,
    rate-threshold detection and interrupts.

    Registers that the chip only accepts in Standby or Ready mode are changed
    by briefly dropping to Standby and then restoring the previous mode.

    Args:
        connection: RegisterConnection (I²C, SMBus, or SPI) pointing at the device.
    """

    SOURCE_DATA_READY     = FXAS21002CSource.SOURCE_DATA_READY
    SOURCE_RATE_THRESHOLD = FXAS21002CSource.SOURCE_RATE_THRESHOLD
    SOURCE_FIFO           = FXAS21002CSource.SOURCE_FIFO

    MODE_STANDBY = 'standby'
    MODE_READY   = 'ready'
    MODE_ACTIVE  = 'active'

    FIFO_OFF      = 'off'
    FIFO_CIRCULAR = 'circular'
    FIFO_STOP     = 'stop'

    def __init__(self, connection):
        super().__init__(connection)
        self._callback = None
        self._int_pin_used = None
        self._poll_stop = True
        self._poll_thread = None
        self._last_status = 0

    # --- helpers --------------------------------------------------------------

    def _modify(self, reg, mask, value):
        cur = self._connection.read_reg(reg, 1)[0]
        self._connection.write_reg(reg, (cur & ~mask & 0xFF) | (value & mask))

    def _enter_standby(self):
        """Drop to Standby; return the previous mode bits for ``_restore``."""
        ctrl1 = self._connection.read_reg(_REG_CTRL_REG1, 1)[0]
        prev = ctrl1 & _MODE_MASK
        if prev:
            self._connection.write_reg(_REG_CTRL_REG1, ctrl1 & ~_MODE_MASK & 0xFF)
        return prev

    def _restore(self, prev):
        """Return to the mode bits saved by ``_enter_standby``."""
        if not prev:
            return
        ctrl1 = self._connection.read_reg(_REG_CTRL_REG1, 1)[0]
        self._connection.write_reg(_REG_CTRL_REG1, (ctrl1 & ~_MODE_MASK & 0xFF) | prev)
        if prev & _ACTIVE:
            time.sleep(1.0 / self._odr + 0.060)
        else:
            time.sleep(0.005)

    # --- configuration --------------------------------------------------------

    def configure(self, odr=100, full_scale=250, bandwidth=0, double_range=False):
        """Configure ODR, full scale, low-pass bandwidth and range doubling.

        Goes to Standby, writes ``CTRL_REG0`` / ``CTRL_REG3`` / ``DR`` and
        returns to the previous mode.

        Args:
            odr: Output data rate in Hz: 12.5, 25, 50, 100, 200, 400 or 800.
            full_scale: Full scale in dps: 250, 500, 1000 or 2000.
            bandwidth: Low-pass cutoff code 0-2 (``BW``; 0 = widest).
            double_range: True to double every full scale (``FS_DOUBLE``).

        Raises:
            ValueError: If an argument is out of range.
        """
        if odr not in _ODR_CODE:
            raise ValueError('odr must be 12.5, 25, 50, 100, 200, 400 or 800')
        if full_scale not in _FS_CODE:
            raise ValueError('full_scale must be 250, 500, 1000 or 2000')
        if bandwidth < 0 or bandwidth > 2:
            raise ValueError('bandwidth must be 0..2')
        prev = self._enter_standby()
        self._modify(_REG_CTRL_REG0, 0xC3, (bandwidth << 6) | _FS_CODE[full_scale])
        self._modify(_REG_CTRL_REG3, 0x01, 1 if double_range else 0)
        self._modify(_REG_CTRL_REG1, 0x1C, _ODR_CODE[odr] << 2)
        self._full_scale = full_scale
        self._double = bool(double_range)
        self._odr = odr
        self._restore(prev)

    def set_mode(self, mode):
        """Set the power mode.

        Waits the datasheet transition time when entering Active (1/ODR +
        60 ms from Standby, 1/ODR + 5 ms from Ready).

        Args:
            mode: ``'standby'``, ``'ready'`` or ``'active'``.

        Raises:
            ValueError: If ``mode`` is not one of the three names.
        """
        if mode not in (self.MODE_STANDBY, self.MODE_READY, self.MODE_ACTIVE):
            raise ValueError("mode must be 'standby', 'ready' or 'active'")
        ctrl1 = self._connection.read_reg(_REG_CTRL_REG1, 1)[0]
        was = ctrl1 & _MODE_MASK
        bits = {self.MODE_STANDBY: 0, self.MODE_READY: _READY, self.MODE_ACTIVE: _ACTIVE}[mode]
        self._connection.write_reg(_REG_CTRL_REG1, (ctrl1 & ~_MODE_MASK & 0xFF) | bits)
        if bits & _ACTIVE:
            extra = 0.005 if was & _READY and not was & _ACTIVE else 0.060
            time.sleep(1.0 / self._odr + extra)
        elif bits:
            time.sleep(0.005)

    def reset(self):
        """Software-reset the chip and re-apply the Minimal defaults.

        The device does not acknowledge the ``RST`` write, so the resulting
        NACK is tolerated. After the boot (polled via ``WHO_AM_I``) the
        defaults are written and the chip is left in Standby; call
        ``set_mode('active')`` to resume measurement.
        """
        try:
            self._connection.write_reg(_REG_CTRL_REG1, 0x40)
        except OSError:
            pass
        for _ in range(20):
            time.sleep(0.005)
            try:
                if self._connection.read_reg(_REG_WHO_AM_I, 1)[0] == _WHO_AM_I_VALUE:
                    break
            except OSError:
                pass
        self._full_scale = 250
        self._double = False
        self._odr = 100
        self._connection.write_reg(_REG_CTRL_REG0, _CTRL_REG0_DEFAULT)
        self._connection.write_reg(_REG_CTRL_REG1, _CTRL_REG1_DEFAULT)

    def who_am_i(self):
        """Read the device ID register.

        Returns:
            int: ``WHO_AM_I`` (0xD7).
        """
        return self._connection.read_reg(_REG_WHO_AM_I, 1)[0]

    # --- measurement ----------------------------------------------------------

    def gyro_raw(self):
        """Read raw 16-bit signed angular rate values.

        Returns:
            tuple: ``(x_raw, y_raw, z_raw)`` signed 16-bit counts.
        """
        return self._read_raw()

    def gyro_dps(self):
        """Read angular rate in degrees per second.

        Returns:
            tuple: ``(x_dps, y_dps, z_dps)``.
        """
        sens = self._sensitivity() * 1e-3
        x, y, z = self._read_raw()
        return (x * sens, y * sens, z * sens)

    def temperature(self):
        """Read the die temperature.

        ``TEMP`` is 8-bit two's complement, 1 °C/LSB; it is factory
        compensated only while the device is Active.

        Returns:
            int: Temperature in °C.
        """
        return to_signed(self._connection.read_reg(_REG_TEMP, 1)[0], 8)

    def data_ready(self):
        """Check whether a new X/Y/Z sample set is ready.

        Returns:
            bool: True if ``DR_STATUS[ZYXDR]`` (bit 3) is set.
        """
        return bool(self._connection.read_reg(_REG_DR_STATUS, 1)[0] & 0x08)

    def read_status(self):
        """Read ``DR_STATUS`` (data-ready and overwrite flags).

        Returns:
            int: The raw ``DR_STATUS`` byte.
        """
        return self._connection.read_reg(_REG_DR_STATUS, 1)[0]

    def self_test(self):
        """Run the built-in self-test and return the per-axis response.

        Measures at ±2000 dps with ``ST`` = 0 and ``ST`` = 1 and returns the
        difference. The datasheet expects an absolute delta of 7000-25000
        counts per axis; the device must be stationary. The previous
        configuration and mode are restored afterwards.

        Returns:
            tuple: ``(dx, dy, dz)`` raw count deltas.
        """
        was_mode = self._enter_standby()
        saved_fs, saved_double = self._full_scale, self._double
        reg0 = self._connection.read_reg(_REG_CTRL_REG0, 1)[0]
        reg3 = self._connection.read_reg(_REG_CTRL_REG3, 1)[0]
        ctrl1 = self._connection.read_reg(_REG_CTRL_REG1, 1)[0] & ~_MODE_MASK & 0xFF
        self._connection.write_reg(_REG_CTRL_REG0, reg0 & 0xFC)
        self._connection.write_reg(_REG_CTRL_REG3, reg3 & 0xFE)
        samples = []
        for st in (0x00, 0x20):
            self._connection.write_reg(_REG_CTRL_REG1, ctrl1 & ~0x20 & 0xFF | st)
            self._connection.write_reg(_REG_CTRL_REG1, ctrl1 & ~0x20 & 0xFF | st | _ACTIVE)
            time.sleep(1.0 / self._odr + 0.060)
            samples.append(self._read_raw())
            self._connection.write_reg(_REG_CTRL_REG1, ctrl1 & ~0x20 & 0xFF | st)
        self._connection.write_reg(_REG_CTRL_REG1, ctrl1 & ~0x20 & 0xFF)
        self._connection.write_reg(_REG_CTRL_REG0, reg0)
        self._connection.write_reg(_REG_CTRL_REG3, reg3)
        self._full_scale, self._double = saved_fs, saved_double
        self._restore(was_mode)
        return tuple(samples[1][i] - samples[0][i] for i in range(3))

    # --- filters --------------------------------------------------------------

    def set_high_pass(self, enable, cutoff=0):
        """Enable or disable the high-pass filter and select its cutoff.

        Args:
            enable: True to enable (``HPF_EN``).
            cutoff: ``SEL`` cutoff code 0-3 (0 = highest cutoff; the value in
                Hz depends on the ODR).

        Raises:
            ValueError: If ``cutoff`` is not 0..3.
        """
        if cutoff < 0 or cutoff > 3:
            raise ValueError('cutoff must be 0..3')
        prev = self._enter_standby()
        self._modify(_REG_CTRL_REG0, 0x1C, (cutoff << 3) | (0x04 if enable else 0))
        self._restore(prev)

    # --- FIFO -----------------------------------------------------------------

    def set_fifo(self, mode, watermark=0):
        """Configure the 32-sample FIFO.

        Args:
            mode: ``'off'``, ``'circular'`` or ``'stop'``.
            watermark: Watermark 0-32 (0 = no watermark flag).

        Raises:
            ValueError: If an argument is out of range.
        """
        codes = {self.FIFO_OFF: 0, self.FIFO_CIRCULAR: 1, self.FIFO_STOP: 2}
        if mode not in codes:
            raise ValueError("mode must be 'off', 'circular' or 'stop'")
        if watermark < 0 or watermark > 32:
            raise ValueError('watermark must be 0..32')
        prev = self._enter_standby()
        # Stop mode may only be left via the disabled state.
        self._connection.write_reg(_REG_F_SETUP, 0x00)
        if codes[mode]:
            self._connection.write_reg(_REG_F_SETUP, (codes[mode] << 6) | (watermark & 0x3F))
        self._restore(prev)

    def fifo_count(self):
        """Read the number of samples in the FIFO (``F_STATUS[F_CNT]``).

        Returns:
            int: Sample count 0-32.
        """
        return self._connection.read_reg(_REG_F_STATUS, 1)[0] & 0x3F

    def read_fifo(self):
        """Drain the FIFO, one 6-byte burst per sample.

        Each burst starts at ``OUT_X_MSB`` so the head sample is exposed and
        then advances when ``OUT_Z_MSB`` is read.

        Returns:
            list: ``(x_rad_s, y_rad_s, z_rad_s)`` tuples, oldest first.
        """
        scale = self._sensitivity() * 1e-3 * _DPS_TO_RAD
        result = []
        for _ in range(self.fifo_count()):
            x, y, z = self._read_raw()
            result.append((x * scale, y * scale, z * scale))
        return result

    def set_wrap_to_one(self, enable):
        """Select where the register auto-increment wraps after ``OUT_Z_LSB``.

        Args:
            enable: True to wrap to ``OUT_X_MSB`` (0x01) so several FIFO
                samples can be read in one burst; False to wrap to ``STATUS``.
        """
        prev = self._enter_standby()
        self._modify(_REG_CTRL_REG3, 0x08, 0x08 if enable else 0)
        self._restore(prev)

    # --- rate threshold -------------------------------------------------------

    def set_rate_threshold(self, threshold_dps, axes='xyz', count=1, latch=False,
                           clear_on_below=False):
        """Configure rate-threshold detection.

        ``THS`` = round(threshold / (256 × sensitivity)) − 1, clamped 0-127.

        Args:
            threshold_dps: Threshold in °/s (absolute value).
            axes: Subset of ``'xyz'`` to monitor.
            count: Debounce count in ODR periods, 0-255.
            latch: True to latch events until ``read_rate_threshold`` (``ELE``).
            clear_on_below: True to reset the debounce counter when the rate
                falls below the threshold (``DBCNTM``) instead of decrementing it.

        Raises:
            ValueError: If an argument is out of range.
        """
        if count < 0 or count > 255:
            raise ValueError('count must be 0..255')
        mask = 0
        for ch in axes:
            if ch not in 'xyz':
                raise ValueError("axes must be a subset of 'xyz'")
            mask |= {'x': 0x01, 'y': 0x02, 'z': 0x04}[ch]
        ths = int(round(abs(threshold_dps) / (256 * self._sensitivity() * 1e-3))) - 1
        ths = max(0, min(127, ths))
        prev = self._enter_standby()
        self._connection.write_reg(_REG_RT_CFG, mask | (0x08 if latch else 0))
        self._connection.write_reg(_REG_RT_THS, (0x80 if clear_on_below else 0) | ths)
        self._connection.write_reg(_REG_RT_COUNT, count)
        self._restore(prev)

    def read_rate_threshold(self):
        """Read ``RT_SRC``; this clears latched events.

        Returns:
            int: The raw ``RT_SRC`` byte (bit 6 EA, per-axis event and polarity bits).
        """
        return self._connection.read_reg(_REG_RT_SRC, 1)[0]

    # --- interrupts -----------------------------------------------------------

    def set_interrupt_pin(self, active_high=False, open_drain=False):
        """Configure the INT1/INT2 polarity and driver (``IPOL``, ``PP_OD``).

        Args:
            active_high: True for active-high (default active-low).
            open_drain: True for open-drain (open-source when active-high).
        """
        self._modify(_REG_CTRL_REG2, 0x03,
                     (0x02 if active_high else 0) | (0x01 if open_drain else 0))

    def enable_interrupt(self, source, pin=1):
        """Enable one interrupt source and route it to INT1 or INT2.

        Args:
            source: A ``SOURCE_*`` mask (one source).
            pin: 1 for INT1, 2 for INT2.

        Raises:
            ValueError: If the source or pin is invalid.
        """
        if pin not in (1, 2):
            raise ValueError('pin must be 1 or 2')
        if source not in _SOURCE_BITS:
            raise ValueError('source must be a single SOURCE_* constant')
        en, cfg = _SOURCE_BITS[source]
        self._modify(_REG_CTRL_REG2, en | cfg, en | (cfg if pin == 1 else 0))

    def disable_interrupt(self, source):
        """Disable one interrupt source.

        Args:
            source: A ``SOURCE_*`` mask (one source).

        Raises:
            ValueError: If the source is invalid.
        """
        if source not in _SOURCE_BITS:
            raise ValueError('source must be a single SOURCE_* constant')
        self._modify(_REG_CTRL_REG2, _SOURCE_BITS[source][0], 0)

    def poll_interrupt(self):
        """Read ``INT_SRC_FLAG`` and return the source bits.

        Data-ready clears by reading the output registers; a latched rate
        threshold by ``read_rate_threshold``.

        Returns:
            int: A mask of ``SOURCE_*`` constants.
        """
        return self._connection.read_reg(_REG_INT_SRC_FLAG, 1)[0] & 0x07

    def on_interrupt(self, callback, pin=1):
        """Subscribe to the INT1 or INT2 line.

        The edge follows the configured polarity. Without an INT pin on the
        connection a 5 ms polling thread takes over.

        Args:
            callback: Callable(status: int) receiving the
                :meth:`poll_interrupt` mask.
            pin: 1 for INT1, 2 for INT2 (the line the caller wired as the
                connection's INT pin).

        Raises:
            ValueError: If the pin is not 1 or 2.
        """
        if pin not in (1, 2):
            raise ValueError('pin must be 1 or 2')
        self._callback = callback
        int_pin = getattr(self._connection, 'int_pin', None)
        self._int_pin_used = int_pin
        if int_pin is not None:
            from periph.connection.input_pin import InputPin
            active_high = bool(self._connection.read_reg(_REG_CTRL_REG2, 1)[0] & 0x02)
            int_pin.on_edge(self._int_handler,
                            InputPin.RISING if active_high else InputPin.FALLING)
        else:
            self._last_status = self.poll_interrupt()
            self._poll_stop = False
            try:
                import threading as _threading
            except ImportError:
                return
            self._poll_thread = _threading.Thread(target=self._poll_loop, daemon=True)
            self._poll_thread.start()

    def off_interrupt(self):
        """Unsubscribe from the INT line (or stop the polling thread)."""
        if self._int_pin_used is not None:
            self._int_pin_used.off_edge(self._int_handler)
            self._int_pin_used = None
        else:
            self._poll_stop = True
        self._callback = None

    def _int_handler(self):
        status = self.poll_interrupt()
        if self._callback:
            self._callback(status)

    def _poll_loop(self):
        while not self._poll_stop:
            status = self.poll_interrupt()
            if status != self._last_status:
                self._last_status = status
                if self._callback:
                    self._callback(status)
            time.sleep(0.005)
