"""LSM6DSL — 6-axis inertial measurement unit (STMicroelectronics).

3-axis accelerometer (±2 … ±16 g), 3-axis gyroscope (±125 … ±2000 dps) and a
16-bit temperature sensor, with a 4 kB FIFO, two interrupt pins and an
embedded function block (pedometer, tilt, significant motion, wake-up,
free-fall, tap, 4D/6D orientation, inactivity).

Communicates over I²C at address 0x6A (SDO/SA0 = GND) or 0x6B (SDO/SA0 =
VDD_IO), or over 4-wire SPI (mode 3, read bit 0x80, no multi-byte bit; the
address auto-increments while CTRL3_C.IF_INC = 1). The sensor-hub I²C master,
magnetometer correction, sensor sync, DEN, wrist tilt and 3-wire SPI are out
of scope.
"""

import time

from periph.connection.register import to_signed

_G = 9.80665
_DEG_TO_RAD = 3.141592653589793 / 180.0


class LSM6DSLMinimal:
    """LSM6DSL minimal interface — acceleration and angular rate.

    Runs the initialisation sequence: soft reset, ``WHO_AM_I`` check, block
    data update and address auto-increment on, then both sensors on.

    Default configuration (baked in at construction):
        - Accelerometer ±2 g, gyroscope ±250 dps
        - Both output data rates 104 Hz, high-performance mode
        - FIFO bypass, all interrupt routes off, embedded functions off

    Args:
        connection: RegisterConnection (I²C, SMBus or SPI built with
            ``read_bit=0x80``) pointing at the device.

    Raises:
        ValueError: If WHO_AM_I does not read 0x6A.
        OSError: If the soft reset does not complete.
    """

    _REG_FUNC_CFG_ACCESS = 0x01
    _REG_FIFO_CTRL1 = 0x06
    _REG_FIFO_CTRL2 = 0x07
    _REG_FIFO_CTRL3 = 0x08
    _REG_FIFO_CTRL4 = 0x09
    _REG_FIFO_CTRL5 = 0x0A
    _REG_DRDY_PULSE = 0x0B
    _REG_INT1_CTRL = 0x0D
    _REG_INT2_CTRL = 0x0E
    _REG_WHO_AM_I = 0x0F
    _REG_CTRL1_XL = 0x10
    _REG_CTRL2_G = 0x11
    _REG_CTRL3_C = 0x12
    _REG_CTRL4_C = 0x13
    _REG_CTRL5_C = 0x14
    _REG_CTRL6_C = 0x15
    _REG_CTRL7_G = 0x16
    _REG_CTRL8_XL = 0x17
    _REG_CTRL10_C = 0x19
    _REG_WAKE_UP_SRC = 0x1B
    _REG_STATUS = 0x1E
    _REG_OUT_TEMP_L = 0x20
    _REG_OUTX_L_G = 0x22
    _REG_OUTX_L_XL = 0x28
    _REG_FIFO_STATUS1 = 0x3A
    _REG_FIFO_STATUS2 = 0x3B
    _REG_FIFO_STATUS3 = 0x3C
    _REG_FIFO_DATA = 0x3E
    _REG_TIMESTAMP0 = 0x40
    _REG_TIMESTAMP2 = 0x42
    _REG_STEP_COUNTER = 0x4B
    _REG_FUNC_SRC1 = 0x53
    _REG_TAP_CFG = 0x58
    _REG_TAP_THS_6D = 0x59
    _REG_INT_DUR2 = 0x5A
    _REG_WAKE_UP_THS = 0x5B
    _REG_WAKE_UP_DUR = 0x5C
    _REG_FREE_FALL = 0x5D
    _REG_MD1_CFG = 0x5E
    _REG_MD2_CFG = 0x5F
    _REG_X_OFS_USR = 0x73

    _BANKA_PEDO_THS = 0x0F
    _BANKA_SM_THS = 0x13
    _BANKA_PEDO_DEB = 0x14

    _WHO_AM_I_VALUE = 0x6A
    _FS_XL_CODE = (0, 2, 3, 1)

    def __init__(self, connection):
        self._connection = connection
        self._ctrl1 = 0x00
        self._ctrl2 = 0x00
        self._ctrl3 = 0x04
        self._ctrl4 = 0x00
        self._ctrl6 = 0x00
        self._ctrl7 = 0x00
        self._ctrl8 = 0x00
        self._ctrl10 = 0x00
        self._accel_fs = 0
        self._gyro_fs = 1
        self._accel_sens = 0.061
        self._gyro_sens = 8.75
        self._reset_and_configure()

    def _reset_and_configure(self):
        time.sleep(0.035)
        self._connection.write_reg(self._REG_CTRL3_C, 0x01)         # SW_RESET
        deadline = time.time() + 0.1
        while self._connection.read_reg(self._REG_CTRL3_C, 1)[0] & 0x01:
            if time.time() > deadline:
                raise OSError('LSM6DSL soft reset did not complete')
            time.sleep(0.001)
        time.sleep(0.035)
        who = self._connection.read_reg(self._REG_WHO_AM_I, 1)[0]
        if who != self._WHO_AM_I_VALUE:
            raise ValueError('LSM6DSL WHO_AM_I: expected 0x{:02X}, got 0x{:02X}'.format(
                self._WHO_AM_I_VALUE, who))
        self._ctrl3 = 0x44                                          # BDU=1, IF_INC=1
        self._connection.write_reg(self._REG_CTRL3_C, self._ctrl3)
        self._accel_fs, self._gyro_fs = 0, 1
        self._update_sens()
        self._ctrl1 = 0x40                                          # 104 Hz, ±2 g
        self._ctrl2 = 0x40                                          # 104 Hz, ±250 dps
        self._connection.write_reg(self._REG_CTRL1_XL, self._ctrl1)
        self._connection.write_reg(self._REG_CTRL2_G, self._ctrl2)
        time.sleep(0.08)

    def _update_sens(self):
        self._accel_sens = 0.061 * (1 << self._accel_fs)            # mg/LSB
        self._gyro_sens = 4.375 * (1 << self._gyro_fs)              # mdps/LSB

    def _vec(self, reg, sens, scale):
        raw = self._connection.read_reg(reg, 6)
        return tuple(to_signed(raw[2 * i] | (raw[2 * i + 1] << 8), 16) * sens / 1000.0 * scale
                     for i in range(3))

    def accel(self):
        """Read linear acceleration.

        Returns:
            tuple[float, float, float]: (x, y, z) in m/s².
        """
        return self._vec(self._REG_OUTX_L_XL, self._accel_sens, _G)

    def gyro(self):
        """Read angular rate.

        Returns:
            tuple[float, float, float]: (x, y, z) in rad/s.
        """
        return self._vec(self._REG_OUTX_L_G, self._gyro_sens, _DEG_TO_RAD)


class LSM6DSLFull(LSM6DSLMinimal):
    """LSM6DSL full interface — extends :class:`LSM6DSLMinimal`.

    Adds raw and burst reads, temperature, timestamp, full-scale / ODR /
    filter configuration, accelerometer offsets, the FIFO, the embedded
    functions (wake-up, free-fall, tap, orientation, inactivity, pedometer,
    tilt, significant motion), self-test and interrupts.

    Args:
        connection: RegisterConnection (I²C, SMBus or SPI) pointing at the device.
    """

    SOURCE_DATA_READY_XL = 0x0001
    SOURCE_DATA_READY_G = 0x0002
    SOURCE_DATA_READY_TEMP = 0x0004
    SOURCE_FIFO_THRESHOLD = 0x0008
    SOURCE_FIFO_OVERRUN = 0x0010
    SOURCE_FIFO_FULL = 0x0020
    SOURCE_WAKE_UP = 0x0040
    SOURCE_FREE_FALL = 0x0080
    SOURCE_SLEEP = 0x0100
    SOURCE_SINGLE_TAP = 0x0200
    SOURCE_DOUBLE_TAP = 0x0400
    SOURCE_ORIENTATION = 0x0800
    SOURCE_TILT = 0x1000
    SOURCE_STEP_DETECTED = 0x2000
    SOURCE_SIGNIFICANT_MOTION = 0x4000
    SOURCE_STEP_OVERFLOW = 0x8000

    # source -> (INTx_CTRL bit, MDx_CFG bit, allowed pins)
    _ROUTES = {
        0x0001: (0x01, 0, (1, 2)),
        0x0002: (0x02, 0, (1, 2)),
        0x0004: (0x04, 0, (2,)),
        0x0008: (0x08, 0, (1, 2)),
        0x0010: (0x10, 0, (1, 2)),
        0x0020: (0x20, 0, (1, 2)),
        0x0040: (0, 0x20, (1, 2)),
        0x0080: (0, 0x10, (1, 2)),
        0x0100: (0, 0x80, (1, 2)),
        0x0200: (0, 0x40, (1, 2)),
        0x0400: (0, 0x08, (1, 2)),
        0x0800: (0, 0x04, (1, 2)),
        0x1000: (0, 0x02, (1, 2)),
        0x2000: (0x80, 0, (1,)),
        0x4000: (0x40, 0, (1,)),
        0x8000: (0x40, 0, (2,)),
    }

    _FUNC_PEDO = 1
    _FUNC_TILT = 2
    _FUNC_SIGM = 4
    _FUNC_FILT = 8

    def __init__(self, connection):
        self._tap_cfg = 0x00
        self._tap_ths = 0x00
        self._wake_ths = 0x00
        self._wake_dur = 0x00
        self._int1 = 0x00
        self._int2 = 0x00
        self._md1 = 0x00
        self._md2 = 0x00
        self._fifo_mode_odr = 0x00
        self._func_users = 0
        self._int_callback = None
        self._int_handler = None
        self._poll_timer = None
        super().__init__(connection)

    # -- low-level helpers -----------------------------------------------

    def _w(self, reg, value):
        self._connection.write_reg(reg, value & 0xFF)

    def _s16(self, raw, i):
        return to_signed(raw[2 * i] | (raw[2 * i + 1] << 8), 16)

    def _set_ctrl1(self, v):
        self._ctrl1 = v & 0xFF
        self._w(self._REG_CTRL1_XL, self._ctrl1)

    def _set_ctrl2(self, v):
        self._ctrl2 = v & 0xFF
        self._w(self._REG_CTRL2_G, self._ctrl2)

    def _set_ctrl3(self, v):
        self._ctrl3 = (v | 0x44) & 0xFF
        self._w(self._REG_CTRL3_C, self._ctrl3)

    def _set_ctrl4(self, v):
        self._ctrl4 = v & 0xFF
        self._w(self._REG_CTRL4_C, self._ctrl4)

    def _set_ctrl6(self, v):
        self._ctrl6 = v & 0xFF
        self._w(self._REG_CTRL6_C, self._ctrl6)

    def _set_ctrl7(self, v):
        self._ctrl7 = v & 0xFF
        self._w(self._REG_CTRL7_G, self._ctrl7)

    def _set_ctrl8(self, v):
        self._ctrl8 = v & 0xFF
        self._w(self._REG_CTRL8_XL, self._ctrl8)

    def _set_ctrl10(self, v):
        self._ctrl10 = v & 0xFF
        self._w(self._REG_CTRL10_C, self._ctrl10)

    def _set_tap_cfg(self, v):
        self._tap_cfg = v & 0xFF
        self._w(self._REG_TAP_CFG, self._tap_cfg)

    def _basic_ints(self):
        if not self._tap_cfg & 0x80:
            self._set_tap_cfg(self._tap_cfg | 0x80)

    def _func(self, user, on):
        """Track users of CTRL10_C.FUNC_EN and update the bit."""
        if on:
            self._func_users |= user
        else:
            self._func_users &= ~user
        if self._func_users:
            self._set_ctrl10(self._ctrl10 | 0x04)
        else:
            self._set_ctrl10(self._ctrl10 & ~0x04)

    def _bank_a_write(self, writes):
        """Write bank-A registers with both sensors powered down."""
        c1, c2 = self._ctrl1, self._ctrl2
        self._w(self._REG_CTRL1_XL, c1 & 0x0F)
        self._w(self._REG_CTRL2_G, c2 & 0x0F)
        self._w(self._REG_FUNC_CFG_ACCESS, 0x80)
        for reg, val in writes:
            self._w(reg, val)
        self._w(self._REG_FUNC_CFG_ACCESS, 0x00)
        self._w(self._REG_CTRL1_XL, c1)
        self._w(self._REG_CTRL2_G, c2)
        time.sleep(0.08)

    def _full_scale_g(self):
        return 2 << self._accel_fs

    # -- raw data and conversions ----------------------------------------

    def accel_raw(self):
        """Read raw acceleration counts.

        Returns:
            tuple[int, int, int]: Signed 16-bit (x, y, z).
        """
        raw = self._connection.read_reg(self._REG_OUTX_L_XL, 6)
        return tuple(self._s16(raw, i) for i in range(3))

    def gyro_raw(self):
        """Read raw angular-rate counts.

        Returns:
            tuple[int, int, int]: Signed 16-bit (x, y, z).
        """
        raw = self._connection.read_reg(self._REG_OUTX_L_G, 6)
        return tuple(self._s16(raw, i) for i in range(3))

    def read_all(self):
        """Read temperature, angular rate and acceleration in one burst.

        Returns:
            tuple: ``((ax, ay, az) m/s², (gx, gy, gz) rad/s, temp °C)``.
        """
        raw = self._connection.read_reg(self._REG_OUT_TEMP_L, 14)
        temp = 25.0 + self._s16(raw, 0) / 256.0
        gyro = tuple(self._s16(raw, 1 + i) * self._gyro_sens / 1000.0 * _DEG_TO_RAD
                     for i in range(3))
        accel = tuple(self._s16(raw, 4 + i) * self._accel_sens / 1000.0 * _G
                      for i in range(3))
        return accel, gyro, temp

    def temperature(self):
        """Read the die temperature.

        Returns:
            float: Temperature in °C.
        """
        raw = self._connection.read_reg(self._REG_OUT_TEMP_L, 2)
        return 25.0 + self._s16(raw, 0) / 256.0

    def data_ready(self):
        """Read the new-data flags.

        Returns:
            tuple[bool, bool, bool]: (accelerometer, gyroscope, temperature).
        """
        v = self._connection.read_reg(self._REG_STATUS, 1)[0]
        return bool(v & 0x01), bool(v & 0x02), bool(v & 0x04)

    # -- configuration ---------------------------------------------------

    def configure_accel(self, full_scale=0, odr=4, low_power=False):
        """Configure the accelerometer (CTRL1_XL, CTRL6_C.XL_HM_MODE).

        Args:
            full_scale: 0 = ±2 g, 1 = ±4 g, 2 = ±8 g, 3 = ±16 g.
            odr: Output data rate code 0-11 (0 power-down, 1 = 12.5 Hz …
                10 = 6.66 kHz, 11 = 1.6 Hz low power).
            low_power: Disable high-performance mode (low power / normal).

        Raises:
            ValueError: On an out-of-range argument.
        """
        if not 0 <= full_scale <= 3:
            raise ValueError('full_scale must be 0-3')
        if not 0 <= odr <= 11:
            raise ValueError('odr must be 0-11')
        self._accel_fs = full_scale
        self._update_sens()
        self._set_ctrl6((self._ctrl6 & ~0x10) | (0x10 if (low_power or odr == 11) else 0))
        self._set_ctrl1((odr << 4) | (self._FS_XL_CODE[full_scale] << 2) | (self._ctrl1 & 0x03))

    def configure_gyro(self, full_scale=1, odr=4, low_power=False):
        """Configure the gyroscope (CTRL2_G, CTRL7_G.G_HM_MODE).

        Args:
            full_scale: 0 = ±125, 1 = ±250, 2 = ±500, 3 = ±1000, 4 = ±2000 dps.
            odr: Output data rate code 0-10 (0 power-down, 1 = 12.5 Hz …
                10 = 6.66 kHz).
            low_power: Disable high-performance mode (low power / normal).

        Raises:
            ValueError: On an out-of-range argument.
        """
        if not 0 <= full_scale <= 4:
            raise ValueError('full_scale must be 0-4')
        if not 0 <= odr <= 10:
            raise ValueError('odr must be 0-10')
        self._gyro_fs = full_scale
        self._update_sens()
        self._set_ctrl7((self._ctrl7 & ~0x80) | (0x80 if low_power else 0))
        fs = 0x02 if full_scale == 0 else ((full_scale - 1) << 2)
        self._set_ctrl2((odr << 4) | fs)

    def configure_accel_filters(self, lpf1_odr_div4=False, analog_bw_400hz=False, lpf2=False,
                                cutoff=0, high_pass=False, low_noise=False):
        """Configure the accelerometer filter chain (CTRL1_XL, CTRL8_XL).

        Args:
            lpf1_odr_div4: LPF1 bandwidth ODR/4 instead of ODR/2.
            analog_bw_400hz: Analog bandwidth 400 Hz instead of 1.5 kHz.
            lpf2: Select LPF2.
            cutoff: ``HPCF_XL`` 0-3 (LPF2 / high-pass cutoff).
            high_pass: Use the high-pass / slope path.
            low_noise: Composite filter input ODR/4 (low noise).
        """
        if not 0 <= cutoff <= 3:
            raise ValueError('cutoff must be 0-3')
        self._set_ctrl1((self._ctrl1 & ~0x03) | (0x02 if lpf1_odr_div4 else 0) |
                        (0x01 if analog_bw_400hz else 0))
        self._set_ctrl8((self._ctrl8 & 0x11) | (0x80 if lpf2 else 0) | (cutoff << 5) |
                        (0x08 if low_noise else 0) | (0x04 if high_pass else 0))
        self._func(self._FUNC_FILT, bool(lpf2 or high_pass))

    def configure_gyro_filters(self, lpf1=False, bandwidth=0, high_pass=False, hp_cutoff=0):
        """Configure the gyroscope filters (CTRL4_C, CTRL6_C, CTRL7_G).

        Args:
            lpf1: Enable LPF1.
            bandwidth: ``FTYPE`` 0-3 LPF1 bandwidth selection.
            high_pass: Enable the high-pass filter (high-performance mode only).
            hp_cutoff: ``HPM_G`` 0-3 = 16 mHz / 65 mHz / 260 mHz / 1.04 Hz.
        """
        if not (0 <= bandwidth <= 3 and 0 <= hp_cutoff <= 3):
            raise ValueError('bandwidth and hp_cutoff must be 0-3')
        self._set_ctrl4((self._ctrl4 & ~0x02) | (0x02 if lpf1 else 0))
        self._set_ctrl6((self._ctrl6 & ~0x03) | bandwidth)
        self._set_ctrl7((self._ctrl7 & ~0x70) | (0x40 if high_pass else 0) | (hp_cutoff << 4))

    def set_gyro_sleep(self, enabled):
        """Enable or disable gyroscope sleep mode (CTRL4_C.SLEEP).

        Args:
            enabled: True to put the gyroscope in sleep mode.
        """
        self._set_ctrl4((self._ctrl4 & ~0x40) | (0x40 if enabled else 0))

    # -- timestamp -------------------------------------------------------

    def timestamp(self):
        """Read the 24-bit timestamp counter (needs :meth:`enable_timestamp`).

        Returns:
            int: Counter value, wraps at 0xFFFFFF.
        """
        raw = self._connection.read_reg(self._REG_TIMESTAMP0, 3)
        return raw[0] | (raw[1] << 8) | (raw[2] << 16)

    def enable_timestamp(self, enabled=True, high_resolution=False):
        """Enable the timestamp counter (CTRL10_C.TIMER_EN, WAKE_UP_DUR.TIMER_HR).

        Args:
            enabled: Enable the counter.
            high_resolution: 25 µs per LSB instead of 6.4 ms.
        """
        self._wake_dur = (self._wake_dur & ~0x10) | (0x10 if high_resolution else 0)
        self._w(self._REG_WAKE_UP_DUR, self._wake_dur)
        self._set_ctrl10((self._ctrl10 & ~0x20) | (0x20 if enabled else 0))

    def reset_timestamp(self):
        """Reset the timestamp counter (writes 0xAA to TIMESTAMP2_REG)."""
        self._w(self._REG_TIMESTAMP2, 0xAA)

    # -- offsets ---------------------------------------------------------

    def set_accel_offset(self, x, y, z):
        """Set the accelerometer user offsets (volatile).

        Picks the fine weight (2⁻¹⁰ g, ±0.124 g) when every value fits,
        otherwise the coarse weight (2⁻⁶ g, ±1.98 g). The Z value is negated
        because the chip subtracts it.

        Args:
            x: X offset in m/s² (added to the reading).
            y: Y offset in m/s².
            z: Z offset in m/s².
        """
        vals = (x, y, z)
        fine = [int(round(v / _G * 1024)) for v in vals]
        if max(abs(c) for c in fine) <= 127:
            codes, coarse = fine, False
        else:
            codes, coarse = [int(round(v / _G * 64)) for v in vals], True
        codes = [max(-127, min(127, c)) for c in codes]
        codes[2] = -codes[2]
        self._set_ctrl6((self._ctrl6 & ~0x08) | (0x08 if coarse else 0))
        for i in range(3):
            self._w(self._REG_X_OFS_USR + i, codes[i] & 0xFF)

    # -- FIFO ------------------------------------------------------------

    def configure_fifo(self, mode=6, odr=4, gyro_decimation=1, accel_decimation=1,
                       watermark=0, stop_on_threshold=False, temperature=False):
        """Configure the FIFO (FIFO_CTRL1 … FIFO_CTRL5).

        The FIFO is put in bypass first, which empties it.

        Args:
            mode: 0 bypass, 1 FIFO, 3 continuous-to-FIFO, 4
                bypass-to-continuous, 6 continuous.
            odr: FIFO ODR code 1-10 (12.5 Hz … 6.66 kHz); must not exceed
                the sensor ODRs.
            gyro_decimation: 0 = not stored, 1 = none, 2-7 = ÷2 ÷3 ÷4 ÷8 ÷16 ÷32.
            accel_decimation: Same codes for the accelerometer.
            watermark: Threshold in 16-bit words (0-2047, 0 = off).
            stop_on_threshold: Limit the FIFO depth to the threshold.
            temperature: Store temperature as the 4th data set.

        Raises:
            ValueError: On an out-of-range argument.
        """
        if mode not in (0, 1, 3, 4, 6):
            raise ValueError('mode must be 0, 1, 3, 4 or 6')
        if not 0 <= odr <= 10:
            raise ValueError('odr must be 0-10')
        if not (0 <= gyro_decimation <= 7 and 0 <= accel_decimation <= 7):
            raise ValueError('decimation must be 0-7')
        if not 0 <= watermark <= 2047:
            raise ValueError('watermark must be 0-2047')
        self._w(self._REG_FIFO_CTRL5, 0x00)
        self._w(self._REG_FIFO_CTRL1, watermark & 0xFF)
        self._w(self._REG_FIFO_CTRL2, ((watermark >> 8) & 0x07) | (0x08 if temperature else 0))
        self._w(self._REG_FIFO_CTRL3, (gyro_decimation << 3) | accel_decimation)
        self._w(self._REG_FIFO_CTRL4, (0x80 if stop_on_threshold else 0) |
                (0x08 if temperature else 0))
        self._fifo_mode_odr = 0 if mode == 0 else ((odr << 3) | mode)
        self._w(self._REG_FIFO_CTRL5, self._fifo_mode_odr)

    def fifo_status(self):
        """Read ``FIFO_STATUS2``.

        Returns:
            int: Raw byte (bit 7 watermark, 6 overrun, 5 smart-full, 4 empty).
        """
        return self._connection.read_reg(self._REG_FIFO_STATUS2, 1)[0]

    def fifo_count(self):
        """Read the number of unread FIFO words.

        Returns:
            int: ``DIFF_FIFO[10:0]``.
        """
        raw = self._connection.read_reg(self._REG_FIFO_STATUS1, 2)
        return ((raw[1] & 0x07) << 8) | raw[0]

    def fifo_pattern(self):
        """Read the FIFO pattern index of the next word.

        Returns:
            int: 10-bit ``FIFO_PATTERN``.
        """
        raw = self._connection.read_reg(self._REG_FIFO_STATUS3, 2)
        return ((raw[1] & 0x03) << 8) | raw[0]

    def read_fifo(self, words=None):
        """Read 16-bit words from the FIFO (one word per transaction).

        Args:
            words: Number of words (default: all unread).

        Returns:
            bytes: Little-endian words as read; see the spec for the data-set order.
        """
        n = self.fifo_count()
        if words is not None:
            n = min(n, words)
        out = bytearray()
        for _ in range(n):
            out += self._connection.read_reg(self._REG_FIFO_DATA, 2)
        return bytes(out)

    def reset_fifo(self):
        """Empty the FIFO (bypass, then the configured mode again).

        The first sample after a mode switch should be discarded.
        """
        self._w(self._REG_FIFO_CTRL5, 0x00)
        self._w(self._REG_FIFO_CTRL5, self._fifo_mode_odr)

    # -- embedded functions ----------------------------------------------

    def configure_wake_up(self, threshold_g=0.5, duration=0, slope_filter=True):
        """Configure wake-up detection (WAKE_UP_THS, WAKE_UP_DUR, TAP_CFG).

        Args:
            threshold_g: Threshold in g (resolution full scale / 64).
            duration: Wake-up duration in ODR periods (0-3).
            slope_filter: Slope filter (True) or high-pass filter (False).
        """
        code = max(0, min(63, int(round(threshold_g / (self._full_scale_g() / 64.0)))))
        self._wake_ths = (self._wake_ths & 0x80) | code
        self._w(self._REG_WAKE_UP_THS, self._wake_ths)
        self._wake_dur = (self._wake_dur & ~0x60) | ((duration & 3) << 5)
        self._w(self._REG_WAKE_UP_DUR, self._wake_dur)
        self._set_tap_cfg((self._tap_cfg & ~0x10) | (0 if slope_filter else 0x10) | 0x80)

    def configure_free_fall(self, threshold_mg=312, duration=3):
        """Configure free-fall detection (FREE_FALL, WAKE_UP_DUR.FF_DUR5).

        Args:
            threshold_mg: Nearest of 156 / 219 / 250 / 312 / 344 / 406 / 469 / 500 mg.
            duration: Duration in ODR periods (0-63).
        """
        table = (156, 219, 250, 312, 344, 406, 469, 500)
        best = min(range(8), key=lambda i: abs(table[i] - threshold_mg))
        duration = max(0, min(63, duration))
        self._w(self._REG_FREE_FALL, ((duration & 0x1F) << 3) | best)
        self._wake_dur = (self._wake_dur & ~0x80) | (0x80 if duration & 0x20 else 0)
        self._w(self._REG_WAKE_UP_DUR, self._wake_dur)
        self._basic_ints()

    def configure_tap(self, threshold_g=1.0, axes=0b111, shock=2, quiet=2, duration=3,
                      double_tap=True):
        """Configure tap detection (TAP_THS_6D, TAP_CFG, INT_DUR2, WAKE_UP_THS).

        Use an accelerometer ODR of 416 Hz or more for useful tap timing.

        Args:
            threshold_g: Threshold in g (resolution full scale / 32).
            axes: Axis mask (bit 0 X, 1 Y, 2 Z).
            shock: Shock duration code 0-3.
            quiet: Quiet time code 0-3.
            duration: Double-tap gap code 0-15.
            double_tap: Enable double-tap besides single-tap.
        """
        code = max(0, min(31, int(round(threshold_g / (self._full_scale_g() / 32.0)))))
        self._tap_ths = (self._tap_ths & 0xE0) | code
        self._w(self._REG_TAP_THS_6D, self._tap_ths)
        cfg = self._tap_cfg & ~0x0E
        cfg |= (0x08 if axes & 1 else 0) | (0x04 if axes & 2 else 0) | (0x02 if axes & 4 else 0)
        self._set_tap_cfg(cfg | 0x80)
        self._w(self._REG_INT_DUR2, ((duration & 0x0F) << 4) | ((quiet & 3) << 2) | (shock & 3))
        self._wake_ths = (self._wake_ths & 0x3F) | (0x80 if double_tap else 0)
        self._w(self._REG_WAKE_UP_THS, self._wake_ths)

    def tap_status(self):
        """Read the tap source register (clears latched flags).

        Returns:
            tuple[int, int, bool]: (count 0/1/2, axis mask bit 0 X / 1 Y / 2 Z, negative).
        """
        v = self._connection.read_reg(self._REG_WAKE_UP_SRC + 1, 1)[0]
        count = 2 if v & 0x10 else (1 if v & 0x20 else 0)
        axes = (1 if v & 0x04 else 0) | (2 if v & 0x02 else 0) | (4 if v & 0x01 else 0)
        return count, axes, bool(v & 0x08)

    def configure_orientation(self, threshold_deg=80, four_d=False):
        """Configure 4D/6D orientation detection (TAP_THS_6D).

        Args:
            threshold_deg: 80, 70, 60 or 50 degrees (nearest is used).
            four_d: 4D mode (Z-axis position detection off).
        """
        code = min(range(4), key=lambda i: abs((80, 70, 60, 50)[i] - threshold_deg))
        self._tap_ths = (self._tap_ths & 0x1F) | (code << 5) | (0x80 if four_d else 0)
        self._w(self._REG_TAP_THS_6D, self._tap_ths)
        self._basic_ints()

    def orientation(self):
        """Read the 4D/6D source register (clears latched flags).

        Returns:
            int: Raw ``D6D_SRC`` (bits 5:0 ZH ZL YH YL XH XL, bit 6 ``D6D_IA``).
        """
        return self._connection.read_reg(self._REG_WAKE_UP_SRC + 2, 1)[0]

    def configure_inactivity(self, mode=1, sleep_duration=1):
        """Configure activity / inactivity (TAP_CFG.INACT_EN, WAKE_UP_DUR.SLEEP_DUR).

        Args:
            mode: 0 off, 1 accelerometer to 12.5 Hz, 2 plus gyroscope sleep,
                3 plus gyroscope power-down.
            sleep_duration: Inactivity time in units of 512 / ODR (0-15).
        """
        if not 0 <= mode <= 3:
            raise ValueError('mode must be 0-3')
        self._wake_dur = (self._wake_dur & ~0x0F) | (sleep_duration & 0x0F)
        self._w(self._REG_WAKE_UP_DUR, self._wake_dur)
        self._set_tap_cfg((self._tap_cfg & ~0x60) | (mode << 5) | 0x80)

    def enable_basic_interrupts(self, enabled=True):
        """Set ``TAP_CFG.INTERRUPTS_ENABLE`` (wake-up, free-fall, tap, 6D, inactivity).

        Args:
            enabled: True to enable.
        """
        self._set_tap_cfg((self._tap_cfg & ~0x80) | (0x80 if enabled else 0))

    def configure_pedometer(self, threshold=16, use_4g=False, debounce_time=13, debounce_steps=6):
        """Configure the pedometer (bank A, performed with the sensors powered down).

        Args:
            threshold: Minimum peak threshold ``ths_min`` (0-31).
            use_4g: Process 4 g data instead of 2 g.
            debounce_time: ``DEB_TIME`` (0-31, × 80 ms).
            debounce_steps: ``DEB_STEP`` (0-7).
        """
        self._bank_a_write(((self._BANKA_PEDO_THS, (0x80 if use_4g else 0) | (threshold & 0x1F)),
                            (self._BANKA_PEDO_DEB, ((debounce_time & 0x1F) << 3) |
                             (debounce_steps & 0x07))))

    def enable_pedometer(self, enabled=True):
        """Enable the pedometer and step detector (CTRL10_C.PEDO_EN, FUNC_EN).

        Args:
            enabled: True to enable.
        """
        self._set_ctrl10((self._ctrl10 & ~0x10) | (0x10 if enabled else 0))
        self._func(self._FUNC_PEDO, enabled)

    def step_count(self):
        """Read the step counter.

        Returns:
            int: 16-bit step count.
        """
        raw = self._connection.read_reg(self._REG_STEP_COUNTER, 2)
        return raw[0] | (raw[1] << 8)

    def reset_step_count(self):
        """Reset the step counter (pulses CTRL10_C.PEDO_RST_STEP)."""
        self._w(self._REG_CTRL10_C, self._ctrl10 | 0x02)
        self._w(self._REG_CTRL10_C, self._ctrl10)

    def enable_tilt(self, enabled=True):
        """Enable tilt detection (CTRL10_C.TILT_EN, FUNC_EN).

        Args:
            enabled: True to enable.
        """
        self._set_ctrl10((self._ctrl10 & ~0x08) | (0x08 if enabled else 0))
        self._func(self._FUNC_TILT, enabled)

    def configure_significant_motion(self, threshold=6):
        """Configure the significant-motion threshold (bank A ``SM_THS``).

        Args:
            threshold: 8-bit threshold (the datasheet states no units).
        """
        self._bank_a_write(((self._BANKA_SM_THS, threshold & 0xFF),))

    def enable_significant_motion(self, enabled=True):
        """Enable significant-motion detection (CTRL10_C.SIGN_MOTION_EN, FUNC_EN).

        Args:
            enabled: True to enable.
        """
        self._set_ctrl10((self._ctrl10 & ~0x01) | (0x01 if enabled else 0))
        self._func(self._FUNC_SIGM, enabled)

    # -- self-test -------------------------------------------------------

    def _wait_sample(self, mask):
        deadline = time.time() + 0.5
        while not self._connection.read_reg(self._REG_STATUS, 1)[0] & mask:
            if time.time() > deadline:
                raise OSError('LSM6DSL timeout waiting for data')
            time.sleep(0.001)

    def _avg(self, reg, mask, n=5):
        acc = [0, 0, 0]
        for _ in range(n):
            self._wait_sample(mask)
            raw = self._connection.read_reg(reg, 6)
            for i in range(3):
                acc[i] += self._s16(raw, i)
        return [a / float(n) for a in acc]

    def _self_test(self, ctrl_reg, ctrl_val, st_val, data_reg, mask, saved, lo, hi, lsb, scale):
        self._w(self._REG_CTRL5_C, 0x00)
        try:
            self._w(ctrl_reg, ctrl_val)
            time.sleep(0.1)
            self._wait_sample(mask)
            self._connection.read_reg(data_reg, 6)           # discard
            off = self._avg(data_reg, mask)
            self._w(self._REG_CTRL5_C, st_val)
            time.sleep(0.1)
            self._wait_sample(mask)
            self._connection.read_reg(data_reg, 6)
            on = self._avg(data_reg, mask)
        finally:
            self._w(self._REG_CTRL5_C, 0x00)
            self._w(ctrl_reg, saved)
            time.sleep(0.08)
        delta = [abs(on[i] - off[i]) * lsb for i in range(3)]
        passed = all(lo <= d <= hi for d in delta)
        return passed, tuple(d / 1000.0 * scale for d in delta)

    def self_test_accel(self):
        """Run the accelerometer self-test (keep the device still).

        Returns:
            tuple: ``(passed, (x, y, z) output change in m/s²)``; passes when
            every axis changes by 90-1700 mg.
        """
        return self._self_test(self._REG_CTRL1_XL, 0x30, 0x01, self._REG_OUTX_L_XL, 0x01,
                               self._ctrl1, 90.0, 1700.0, 0.061, _G)

    def self_test_gyro(self):
        """Run the gyroscope self-test (keep the device still).

        Returns:
            tuple: ``(passed, (x, y, z) output change in rad/s)``; passes when
            every axis changes by 150-700 dps.
        """
        return self._self_test(self._REG_CTRL2_G, 0x5C, 0x04, self._REG_OUTX_L_G, 0x02,
                               self._ctrl2, 150000.0, 700000.0, 70.0, _DEG_TO_RAD)

    def reset(self):
        """Soft-reset the chip and wait 35 ms; cached state returns to the reset values."""
        self._w(self._REG_CTRL3_C, 0x01)
        deadline = time.time() + 0.1
        while self._connection.read_reg(self._REG_CTRL3_C, 1)[0] & 0x01:
            if time.time() > deadline:
                raise OSError('LSM6DSL soft reset did not complete')
            time.sleep(0.001)
        time.sleep(0.035)
        self._ctrl1 = self._ctrl2 = self._ctrl4 = self._ctrl6 = 0
        self._ctrl7 = self._ctrl8 = self._ctrl10 = 0
        self._ctrl3 = 0x04
        self._tap_cfg = self._tap_ths = self._wake_ths = self._wake_dur = 0
        self._int1 = self._int2 = self._md1 = self._md2 = 0
        self._fifo_mode_odr = 0
        self._func_users = 0
        self._accel_fs, self._gyro_fs = 0, 1
        self._update_sens()

    # -- interrupts ------------------------------------------------------

    def configure_interrupt_pins(self, active_low=False, open_drain=False, latched=False,
                                 pulsed_data_ready=False, all_on_int1=False):
        """Configure the interrupt pads.

        Args:
            active_low: Pads active low (``H_LACTIVE``).
            open_drain: Open-drain instead of push-pull (``PP_OD``).
            latched: Latch event interrupts until the source register is read.
            pulsed_data_ready: 75 µs data-ready pulses instead of latched.
            all_on_int1: OR every source onto INT1 (``INT2_on_INT1``).
        """
        self._set_ctrl3((self._ctrl3 & ~0x30) | (0x20 if active_low else 0) |
                        (0x10 if open_drain else 0))
        self._set_tap_cfg((self._tap_cfg & ~0x01) | (0x01 if latched else 0))
        self._w(self._REG_DRDY_PULSE, 0x80 if pulsed_data_ready else 0x00)
        self._set_ctrl4((self._ctrl4 & ~0x20) | (0x20 if all_on_int1 else 0))

    def _route(self, source, pin, on):
        if source not in self._ROUTES:
            raise ValueError('unknown interrupt source')
        ctrl_bit, md_bit, pins = self._ROUTES[source]
        if pin not in pins:
            raise ValueError('source cannot be routed to INT{}'.format(pin))
        if ctrl_bit:
            if pin == 1:
                self._int1 = (self._int1 | ctrl_bit) if on else (self._int1 & ~ctrl_bit)
                self._w(self._REG_INT1_CTRL, self._int1)
            else:
                self._int2 = (self._int2 | ctrl_bit) if on else (self._int2 & ~ctrl_bit)
                self._w(self._REG_INT2_CTRL, self._int2)
        else:
            if pin == 1:
                self._md1 = (self._md1 | md_bit) if on else (self._md1 & ~md_bit)
                self._w(self._REG_MD1_CFG, self._md1)
            else:
                self._md2 = (self._md2 | md_bit) if on else (self._md2 & ~md_bit)
                self._w(self._REG_MD2_CFG, self._md2)

    def enable_interrupt(self, source, pin=1):
        """Route one interrupt source to INT1 or INT2.

        Args:
            source: One of the ``SOURCE_*`` constants.
            pin: 1 or 2.

        Raises:
            ValueError: On an unknown source or an impossible pin.
        """
        self._route(source, pin, True)
        if self._ROUTES[source][1]:
            self._basic_ints()

    def disable_interrupt(self, source, pin=1):
        """Remove one interrupt source from INT1 or INT2.

        Args:
            source: One of the ``SOURCE_*`` constants.
            pin: 1 or 2.
        """
        self._route(source, pin, False)
        if not (self._md1 or self._md2):
            self.enable_basic_interrupts(False)

    def poll_interrupt(self):
        """Read the status and source registers (clears latched flags).

        Returns:
            int: Combined status using the ``SOURCE_*`` bit layout.
        """
        src = self._connection.read_reg(self._REG_WAKE_UP_SRC, 4)    # WAKE_UP, TAP, D6D, STATUS
        fifo = self._connection.read_reg(self._REG_FIFO_STATUS2, 1)[0]
        func = self._connection.read_reg(self._REG_FUNC_SRC1, 1)[0]
        wu, tap, d6d, st = src
        status = st & 0x07
        status |= ((fifo >> 7) & 1) << 3 | ((fifo >> 6) & 1) << 4 | ((fifo >> 5) & 1) << 5
        status |= (0x40 if wu & 0x08 else 0) | (0x80 if wu & 0x20 else 0) | (0x100 if wu & 0x10 else 0)
        status |= (0x200 if tap & 0x20 else 0) | (0x400 if tap & 0x10 else 0)
        status |= 0x800 if d6d & 0x40 else 0
        status |= (0x1000 if func & 0x20 else 0) | (0x2000 if func & 0x10 else 0)
        status |= (0x4000 if func & 0x40 else 0) | (0x8000 if func & 0x08 else 0)
        return status

    def on_interrupt(self, callback):
        """Subscribe to interrupt-pin assertions.

        Uses the connection's ``int_pin`` when present, otherwise falls back
        to a polling thread.

        Args:
            callback: Function called with the status int from
                :meth:`poll_interrupt`.
        """
        self._int_callback = callback
        int_pin = getattr(self._connection, 'int_pin', None)
        if int_pin is not None and hasattr(int_pin, 'on_edge'):
            self._int_handler = lambda pin: self._dispatch_int()
            int_pin.on_edge(self._int_handler, getattr(int_pin, 'RISING', 1))
        else:
            self._start_polling_fallback()

    def off_interrupt(self):
        """Unsubscribe from interrupt-pin assertions."""
        self._int_callback = None
        int_pin = getattr(self._connection, 'int_pin', None)
        handler = self._int_handler
        if int_pin is not None and handler is not None and hasattr(int_pin, 'off_edge'):
            int_pin.off_edge(handler)
        elif self._poll_timer is not None:
            try:
                self._poll_timer.deinit()
            except Exception:
                pass
            self._poll_timer = None
        self._int_handler = None

    def _dispatch_int(self):
        cb = self._int_callback
        if cb is None:
            return
        try:
            cb(self.poll_interrupt())
        except Exception:
            pass

    def _start_polling_fallback(self):
        try:
            import _thread
        except ImportError:
            import threading

            def _run():
                while self._int_callback is not None:
                    self._dispatch_int()
                    time.sleep(0.005)
            threading.Thread(target=_run, daemon=True).start()
            return

        def _run_mp():
            while self._int_callback is not None:
                self._dispatch_int()
                time.sleep(0.005)
        _thread.start_new_thread(_run_mp, ())
