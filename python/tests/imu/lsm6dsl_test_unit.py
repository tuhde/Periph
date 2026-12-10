import sys

from periph.connection.i2c_mock import I2CConnectionMock
from periph.chips.imu.lsm6dsl import LSM6DSLFull, LSM6DSLMinimal

passed = 0
failed = 0


def check_true(label, condition):
    global passed, failed
    if condition:
        print('PASS', label)
        passed += 1
    else:
        print('FAIL', label)
        failed += 1


def check_close(label, got, expected, tol=1e-3):
    check_true(label, abs(got - expected) <= tol)


def le16(value):
    value &= 0xFFFF
    return value & 0xFF, value >> 8


class LsmMock(I2CConnectionMock):
    """I2C mock: SW_RESET self-clears, status always ready, self-test shifts the output."""

    def __init__(self):
        super().__init__()
        self.registers[0x0F] = 0x6A
        self.registers[0x1E] = 0x07
        self.fifo = bytearray()
        self.st_shift = True

    def write(self, data):
        super().write(data)
        data = bytes(data)
        if len(data) == 2 and data[0] == 0x12:
            self.registers[0x12] = data[1] & ~0x01
        if len(data) == 2 and data[0] == 0x14 and self.st_shift:
            on = data[1] & 0x0F
            if on & 0x01:                           # accelerometer self-test: +200 mg on X (3278 LSB)
                self.set_register(0x28, *le16(3278), *le16(3278), *le16(3278))
            elif on & 0x04:                         # gyroscope self-test: +300 dps (4286 LSB)
                self.set_register(0x22, *le16(4286), *le16(4286), *le16(4286))
            else:
                self.set_register(0x28, *le16(0), *le16(0), *le16(0))
                self.set_register(0x22, *le16(0), *le16(0), *le16(0))

    def write_read(self, data, n):
        if data[0] == 0x3E:
            out = bytes(self.fifo[:n])
            del self.fifo[:n]
            self.writes.append(bytes(data))
            return out.ljust(n, b'\x00')
        return super().write_read(data, n)

    def reg_writes(self, reg):
        return [w[1] for w in self.writes if w[0] == reg and len(w) == 2]


def make(full=True):
    conn = LsmMock()
    return conn, (LSM6DSLFull(conn) if full else LSM6DSLMinimal(conn))


# init sequence
conn, s = make()
init = [w for w in conn.writes if len(w) == 2]
check_true('init_reset', init[0] == bytes([0x12, 0x01]))
check_true('init_ctrl3', bytes([0x12, 0x44]) in init)
check_true('init_ctrl1', bytes([0x10, 0x40]) in init)
check_true('init_ctrl2', init[-1] == bytes([0x11, 0x40]))

bad = I2CConnectionMock()
try:
    LSM6DSLMinimal(bad)
    check_true('who_am_i_mismatch_raises', False)
except (ValueError, OSError):
    check_true('who_am_i_mismatch_raises', True)

# accel / gyro conversion (±2 g, ±250 dps)
conn.set_register(0x28, *le16(16384), *le16(-8192), *le16(0))
ax, ay, az = s.accel()
check_close('accel_x', ax, 16384 * 0.061 / 1000 * 9.80665)
check_close('accel_y', ay, -8192 * 0.061 / 1000 * 9.80665)
check_close('accel_z', az, 0.0)
conn.set_register(0x22, *le16(1000), *le16(-2000), *le16(0))
gx, gy, gz = s.gyro()
check_close('gyro_x', gx, 1000 * 8.75 / 1000 * 3.141592653589793 / 180)
check_close('gyro_y', gy, -2000 * 8.75 / 1000 * 3.141592653589793 / 180)

# raw, read_all, temperature
check_true('accel_raw', s.accel_raw() == (16384, -8192, 0))
check_true('gyro_raw', s.gyro_raw() == (1000, -2000, 0))
conn.set_register(0x20, *le16(512), *le16(1), *le16(2), *le16(3), *le16(4), *le16(5), *le16(6))
a, g, t = s.read_all()
check_close('read_all_temp', t, 27.0)
check_close('read_all_gyro_x', g[0], 1 * 8.75 / 1000 * 3.141592653589793 / 180)
check_close('read_all_accel_z', a[2], 6 * 0.061 / 1000 * 9.80665)
check_close('temperature', s.temperature(), 27.0)
conn.set_register(0x1E, 0x05)
check_true('data_ready', s.data_ready() == (True, False, True))

# configure_accel / gyro
conn.writes = []
s.configure_accel(full_scale=3, odr=6)
check_true('accel_fs16_code', conn.reg_writes(0x10)[-1] == 0x64)       # ODR 6, FS code 01 -> bits 3:2
conn.set_register(0x28, *le16(1000), *le16(0), *le16(0))
check_close('accel_fs16_sens', s.accel()[0], 1000 * 0.488 / 1000 * 9.80665)
s.configure_accel(full_scale=1, odr=4)
check_true('accel_fs4_code', conn.reg_writes(0x10)[-1] == 0x48)
s.configure_accel(full_scale=0, odr=11)
check_true('accel_lowpower_flag', conn.reg_writes(0x15)[-1] & 0x10 == 0x10)
s.configure_accel(full_scale=0, odr=4)
check_true('accel_hp_flag_cleared', conn.reg_writes(0x15)[-1] & 0x10 == 0)
s.configure_gyro(full_scale=0, odr=3)
check_true('gyro_125_code', conn.reg_writes(0x11)[-1] == 0x32)
s.configure_gyro(full_scale=4, odr=7, low_power=True)
check_true('gyro_2000_code', conn.reg_writes(0x11)[-1] == 0x7C)
check_true('gyro_lowpower_flag', conn.reg_writes(0x16)[-1] & 0x80 == 0x80)
conn.set_register(0x22, *le16(100), *le16(0), *le16(0))
check_close('gyro_2000_sens', s.gyro()[0], 100 * 70 / 1000 * 3.141592653589793 / 180)
try:
    s.configure_accel(full_scale=4)
    check_true('accel_bad_fs_raises', False)
except ValueError:
    check_true('accel_bad_fs_raises', True)
s.configure_accel(0, 4)
s.configure_gyro(1, 4)

# filters
conn.writes = []
s.configure_accel_filters(lpf1_odr_div4=True, analog_bw_400hz=True, lpf2=True, cutoff=2,
                          high_pass=False, low_noise=True)
check_true('accel_filter_ctrl1', conn.reg_writes(0x10)[-1] & 0x03 == 0x03)
check_true('accel_filter_ctrl8', conn.reg_writes(0x17)[-1] == 0xC8)
check_true('accel_filter_func_en', conn.reg_writes(0x19)[-1] & 0x04 == 0x04)
s.configure_accel_filters()
check_true('accel_filter_func_en_cleared', conn.reg_writes(0x19)[-1] & 0x04 == 0)
s.configure_gyro_filters(lpf1=True, bandwidth=2, high_pass=True, hp_cutoff=3)
check_true('gyro_filter_ctrl4', conn.reg_writes(0x13)[-1] & 0x02 == 0x02)
check_true('gyro_filter_ctrl6', conn.reg_writes(0x15)[-1] & 0x03 == 0x02)
check_true('gyro_filter_ctrl7', conn.reg_writes(0x16)[-1] & 0x70 == 0x70)
s.set_gyro_sleep(True)
check_true('gyro_sleep', conn.reg_writes(0x13)[-1] & 0x40 == 0x40)

# timestamp
s.enable_timestamp(True, True)
check_true('timestamp_en', conn.reg_writes(0x19)[-1] & 0x20 == 0x20)
check_true('timestamp_hr', conn.reg_writes(0x5C)[-1] & 0x10 == 0x10)
conn.set_register(0x40, 0x01, 0x02, 0x03)
check_true('timestamp_read', s.timestamp() == 0x030201)
s.reset_timestamp()
check_true('timestamp_reset', conn.reg_writes(0x42)[-1] == 0xAA)

# offsets
s.set_accel_offset(9.80665 * 0.0625, 0.0, 9.80665 * 0.0625)
check_true('offset_fine_x', conn.reg_writes(0x73)[-1] == 64)
check_true('offset_fine_z_negated', conn.reg_writes(0x75)[-1] == (-64 & 0xFF))
check_true('offset_fine_weight', conn.reg_writes(0x15)[-1] & 0x08 == 0)
s.set_accel_offset(9.80665 * 1.0, 0.0, 0.0)
check_true('offset_coarse_x', conn.reg_writes(0x73)[-1] == 64)
check_true('offset_coarse_weight', conn.reg_writes(0x15)[-1] & 0x08 == 0x08)

# FIFO
conn.writes = []
s.configure_fifo(mode=6, odr=4, gyro_decimation=1, accel_decimation=2, watermark=300,
                 stop_on_threshold=True, temperature=True)
check_true('fifo_bypass_first', conn.reg_writes(0x0A)[0] == 0x00)
check_true('fifo_wtm_low', conn.reg_writes(0x06)[-1] == 300 & 0xFF)
check_true('fifo_ctrl2', conn.reg_writes(0x07)[-1] == 0x09)
check_true('fifo_ctrl3', conn.reg_writes(0x08)[-1] == 0x0A)
check_true('fifo_ctrl4', conn.reg_writes(0x09)[-1] == 0x88)
check_true('fifo_ctrl5', conn.reg_writes(0x0A)[-1] == 0x26)
conn.set_register(0x3A, 0x03, 0x01, 0x05, 0x01)
check_true('fifo_count', s.fifo_count() == 0x103)
check_true('fifo_pattern', s.fifo_pattern() == 0x105)
conn.set_register(0x3B, 0xA0)
check_true('fifo_status', s.fifo_status() == 0xA0)
conn.set_register(0x3A, 0x02, 0x00)
conn.fifo = bytearray([1, 2, 3, 4])
check_true('read_fifo', s.read_fifo() == bytes([1, 2, 3, 4]))
conn.set_register(0x3A, 0x05, 0x00)
check_true('read_fifo_limit', len(s.read_fifo(words=1)) == 2)
conn.writes = []
s.reset_fifo()
check_true('fifo_reset', conn.reg_writes(0x0A) == [0x00, 0x26])
s.configure_fifo(mode=0)
check_true('fifo_mode0', conn.reg_writes(0x0A)[-1] == 0x00)
try:
    s.configure_fifo(mode=2)
    check_true('fifo_bad_mode_raises', False)
except ValueError:
    check_true('fifo_bad_mode_raises', True)

# wake-up, free-fall, tap, orientation, inactivity
conn.writes = []
s.configure_wake_up(threshold_g=0.5, duration=2, slope_filter=False)
check_true('wake_ths', conn.reg_writes(0x5B)[-1] == 16)               # 0.5 g / (2 g / 64)
check_true('wake_dur', conn.reg_writes(0x5C)[-1] & 0x60 == 0x40)
check_true('wake_hpf', conn.reg_writes(0x58)[-1] & 0x90 == 0x90)
s.configure_free_fall(threshold_mg=300, duration=35)
check_true('ff_reg', conn.reg_writes(0x5D)[-1] == ((35 & 0x1F) << 3 | 3))
check_true('ff_dur5', conn.reg_writes(0x5C)[-1] & 0x80 == 0x80)
s.configure_tap(threshold_g=1.0, axes=0b101, shock=1, quiet=2, duration=5, double_tap=True)
check_true('tap_ths', conn.reg_writes(0x59)[-1] & 0x1F == 16)         # 1 g / (2 g / 32)
check_true('tap_axes', conn.reg_writes(0x58)[-1] & 0x0E == 0x0A)      # X (bit 3) + Z (bit 1)
check_true('tap_dur2', conn.reg_writes(0x5A)[-1] == 0x59)
check_true('tap_double_en', conn.reg_writes(0x5B)[-1] & 0x80 == 0x80)
conn.set_register(0x1C, 0x30 | 0x08 | 0x04)
check_true('tap_status_double', s.tap_status() == (2, 1, True))
conn.set_register(0x1C, 0x20 | 0x01)
check_true('tap_status_single', s.tap_status() == (1, 4, False))
s.configure_orientation(threshold_deg=60, four_d=True)
check_true('orientation_cfg', conn.reg_writes(0x59)[-1] & 0xE0 == 0xC0)
conn.set_register(0x1D, 0x42)
check_true('orientation_read', s.orientation() == 0x42)
s.configure_inactivity(mode=2, sleep_duration=3)
check_true('inact_cfg', conn.reg_writes(0x58)[-1] & 0x60 == 0x40)
check_true('inact_dur', conn.reg_writes(0x5C)[-1] & 0x0F == 3)

# pedometer / tilt / significant motion
conn.writes = []
s.configure_pedometer(threshold=20, use_4g=True, debounce_time=10, debounce_steps=5)
check_true('pedo_bank_open', bytes([0x01, 0x80]) in conn.writes)
check_true('pedo_ths', bytes([0x0F, 0x94]) in conn.writes)
check_true('pedo_deb', bytes([0x14, 0x55]) in conn.writes)
check_true('pedo_bank_closed', conn.reg_writes(0x01)[-1] == 0x00)
check_true('pedo_power_down', conn.reg_writes(0x10)[0] & 0xF0 == 0)
s.enable_pedometer(True)
check_true('pedo_enable', conn.reg_writes(0x19)[-1] & 0x14 == 0x14)
s.enable_tilt(True)
check_true('tilt_enable', conn.reg_writes(0x19)[-1] & 0x0C == 0x0C)
s.enable_pedometer(False)
check_true('func_en_kept_for_tilt', conn.reg_writes(0x19)[-1] & 0x04 == 0x04)
s.enable_tilt(False)
check_true('func_en_cleared', conn.reg_writes(0x19)[-1] & 0x04 == 0)
conn.writes = []
s.configure_significant_motion(10)
check_true('sm_ths', bytes([0x13, 0x0A]) in conn.writes)
s.enable_significant_motion(True)
check_true('sm_enable', conn.reg_writes(0x19)[-1] & 0x05 == 0x05)
conn.set_register(0x4B, 0x34, 0x12)
check_true('step_count', s.step_count() == 0x1234)
conn.writes = []
s.reset_step_count()
check_true('step_reset', [v & 0x02 for v in conn.reg_writes(0x19)] == [2, 0])

# self-test
conn.set_register(0x1E, 0x07)
ok, (x, y, z) = s.self_test_accel()
check_true('self_test_accel_pass', ok)
check_close('self_test_accel_x', x, 3278 * 0.061 / 1000 * 9.80665, 0.01)
ok, (x, y, z) = s.self_test_gyro()
check_true('self_test_gyro_pass', ok)
conn.st_shift = False
ok, _ = s.self_test_accel()
check_true('self_test_accel_fail', not ok)

# interrupts
conn.writes = []
s.enable_interrupt(s.SOURCE_DATA_READY_XL, 1)
check_true('int1_drdy', conn.reg_writes(0x0D)[-1] == 0x01)
s.enable_interrupt(s.SOURCE_FIFO_THRESHOLD, 2)
check_true('int2_fth', conn.reg_writes(0x0E)[-1] == 0x08)
s.enable_interrupt(s.SOURCE_SINGLE_TAP, 1)
check_true('md1_tap', conn.reg_writes(0x5E)[-1] == 0x40)
check_true('basic_ints_on', s._tap_cfg & 0x80 == 0x80)
s.enable_interrupt(s.SOURCE_STEP_DETECTED, 1)
check_true('int1_step', conn.reg_writes(0x0D)[-1] == 0x81)
try:
    s.enable_interrupt(s.SOURCE_STEP_DETECTED, 2)
    check_true('int_bad_pin_raises', False)
except ValueError:
    check_true('int_bad_pin_raises', True)
s.disable_interrupt(s.SOURCE_SINGLE_TAP, 1)
check_true('md1_cleared', conn.reg_writes(0x5E)[-1] == 0x00)
check_true('basic_ints_off', conn.reg_writes(0x58)[-1] & 0x80 == 0)
s.configure_interrupt_pins(active_low=True, open_drain=True, latched=True,
                           pulsed_data_ready=True, all_on_int1=True)
check_true('pins_ctrl3', conn.reg_writes(0x12)[-1] & 0x30 == 0x30)
check_true('pins_lir', conn.reg_writes(0x58)[-1] & 0x01 == 0x01)
check_true('pins_pulsed', conn.reg_writes(0x0B)[-1] == 0x80)
check_true('pins_int2_on_int1', conn.reg_writes(0x13)[-1] & 0x20 == 0x20)

conn.set_register(0x1B, 0x28 | 0x00, 0x20, 0x40, 0x07)     # FF + WU, single tap, 6D, all data ready
conn.set_register(0x3B, 0xE0)
conn.set_register(0x53, 0x78)                              # sig motion, tilt, step, overflow
st = s.poll_interrupt()
expected = (s.SOURCE_DATA_READY_XL | s.SOURCE_DATA_READY_G | s.SOURCE_DATA_READY_TEMP |
            s.SOURCE_FIFO_THRESHOLD | s.SOURCE_FIFO_OVERRUN | s.SOURCE_FIFO_FULL |
            s.SOURCE_WAKE_UP | s.SOURCE_FREE_FALL | s.SOURCE_SINGLE_TAP | s.SOURCE_ORIENTATION |
            s.SOURCE_TILT | s.SOURCE_STEP_DETECTED | s.SOURCE_SIGNIFICANT_MOTION |
            s.SOURCE_STEP_OVERFLOW)
check_true('poll_interrupt', st == expected)

got = []
s.on_interrupt(lambda v: got.append(v))
import time
time.sleep(0.05)
s.off_interrupt()
check_true('on_interrupt_polling', len(got) > 0 and got[0] == expected)

# reset
conn.writes = []
s.reset()
check_true('reset_cmd', conn.writes[0] == bytes([0x12, 0x01]))

print('===DONE: {} passed, {} failed==='.format(passed, failed))
sys.exit(1 if failed else 0)
