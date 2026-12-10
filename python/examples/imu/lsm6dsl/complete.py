from periph.connection.i2c_auto import I2CConnection
from periph.chips.imu.lsm6dsl import LSM6DSLFull
import time

connection = I2CConnection(0x6A)
imu = LSM6DSLFull(connection)                              # Create LSM6DSL driver, (connection) → None

ax, ay, az = imu.accel()                                   # Read 3-axis acceleration, () → (float, float, float) m/s²
                                                           # converts raw counts at 0.061 mg/LSB (±2 g)
gx, gy, gz = imu.gyro()                                    # Read 3-axis angular rate, () → (float, float, float) rad/s
                                                           # converts raw counts at 8.75 mdps/LSB (±250 dps)
rax, ray, raz = imu.accel_raw()                            # Read raw accel counts, () → (int, int, int)
                                                           # one 6-byte burst, signed 16-bit
rgx, rgy, rgz = imu.gyro_raw()                             # Read raw gyro counts, () → (int, int, int)
                                                           # one 6-byte burst, signed 16-bit
accel, gyro, temp = imu.read_all()                         # Read one coherent sample, () → ((float, float, float), (float, float, float), float) m/s², rad/s, °C
                                                           # one 14-byte burst of registers 0x20…0x2D
t = imu.temperature()                                      # Read die temperature, () → float °C
                                                           # 25 + raw / 256
xl, g, tmp = imu.data_ready()                              # Check for new data, () → (bool, bool, bool)
                                                           # STATUS_REG XLDA / GDA / TDA

imu.configure_accel(full_scale=1, odr=5, low_power=False)  # Configure accelerometer, (full_scale=0, odr=4, low_power=False) → None
                                                           # 0=±2, 1=±4, 2=±8, 3=±16 g; odr code 5 = 208 Hz
imu.configure_gyro(full_scale=2, odr=5, low_power=False)   # Configure gyroscope, (full_scale=1, odr=4, low_power=False) → None
                                                           # 0=±125, 1=±250, 2=±500, 3=±1000, 4=±2000 dps
imu.configure_accel_filters(False, False, True, 1, False, False)  # Configure accel filters, (lpf1_odr_div4=False, analog_bw_400hz=False, lpf2=False, cutoff=0, high_pass=False, low_noise=False) → None
                                                           # LPF2 with HPCF 1 = ODR/100
imu.configure_gyro_filters(True, 1, False, 0)              # Configure gyro filters, (lpf1=False, bandwidth=0, high_pass=False, hp_cutoff=0) → None
                                                           # LPF1 with FTYPE 1
imu.set_gyro_sleep(False)                                  # Set gyro sleep, (enabled) → None
                                                           # CTRL4_C.SLEEP

imu.enable_timestamp(True, False)                          # Enable timestamp, (enabled=True, high_resolution=False) → None
                                                           # 6.4 ms per LSB
time.sleep(0.2)
ts = imu.timestamp()                                       # Read timestamp, () → int
                                                           # 24-bit counter
imu.reset_timestamp()                                      # Reset timestamp, () → None
                                                           # writes 0xAA to TIMESTAMP2_REG
imu.set_accel_offset(0.0, 0.0, 0.0)                        # Set accel offsets, (x, y, z) → None m/s²
                                                           # fine weight 2^-10 g per LSB

imu.configure_fifo(6, 4, 1, 1, 60, False, False)           # Configure FIFO, (mode=6, odr=4, gyro_decimation=1, accel_decimation=1, watermark=0, stop_on_threshold=False, temperature=False) → None
                                                           # continuous mode, 104 Hz, watermark 60 words
time.sleep(0.5)
status = imu.fifo_status()                                 # Read FIFO flags, () → int
                                                           # raw FIFO_STATUS2 byte
count = imu.fifo_count()                                   # Read FIFO fill, () → int words
                                                           # DIFF_FIFO[10:0]
pattern = imu.fifo_pattern()                               # Read FIFO pattern, () → int
                                                           # index of the next word
data = imu.read_fifo(None)                                 # Drain the FIFO, (words=None) → bytes
                                                           # one word per transaction
imu.reset_fifo()                                           # Reset the FIFO, () → None
                                                           # bypass, then the configured mode
imu.configure_fifo(0)                                      # Back to bypass, (mode=6, …) → None
                                                           # FIFO off

imu.configure_wake_up(0.5, 0, True)                        # Configure wake-up, (threshold_g=0.5, duration=0, slope_filter=True) → None
                                                           # threshold resolution full scale / 64
imu.configure_free_fall(312, 3)                            # Configure free fall, (threshold_mg=312, duration=3) → None
                                                           # nearest of 156…500 mg
imu.configure_tap(1.0, 0b111, 2, 2, 3, True)               # Configure tap, (threshold_g=1.0, axes=0b111, shock=2, quiet=2, duration=3, double_tap=True) → None
                                                           # single and double tap on all axes
count_tap, axes, negative = imu.tap_status()               # Read tap event, () → (int, int, bool)
                                                           # TAP_SRC
imu.configure_orientation(80, False)                       # Configure orientation, (threshold_deg=80, four_d=False) → None
                                                           # 6D at 80 degrees
orient = imu.orientation()                                 # Read orientation, () → int
                                                           # raw D6D_SRC
imu.configure_inactivity(1, 1)                             # Configure inactivity, (mode=1, sleep_duration=1) → None
                                                           # accelerometer to 12.5 Hz when inactive
imu.enable_basic_interrupts(True)                          # Enable basic interrupts, (enabled=True) → None
                                                           # TAP_CFG.INTERRUPTS_ENABLE

imu.configure_pedometer(16, False, 13, 6)                  # Configure pedometer, (threshold=16, use_4g=False, debounce_time=13, debounce_steps=6) → None
                                                           # bank A, sensors powered down meanwhile
imu.enable_pedometer(True)                                 # Enable pedometer, (enabled=True) → None
                                                           # CTRL10_C PEDO_EN + FUNC_EN
steps = imu.step_count()                                   # Read step count, () → int
                                                           # 16-bit counter
imu.reset_step_count()                                     # Reset step count, () → None
                                                           # pulses PEDO_RST_STEP
imu.enable_tilt(True)                                      # Enable tilt detection, (enabled=True) → None
                                                           # CTRL10_C TILT_EN
imu.configure_significant_motion(6)                        # Configure significant motion, (threshold=6) → None
                                                           # bank A SM_THS
imu.enable_significant_motion(True)                        # Enable significant motion, (enabled=True) → None
                                                           # CTRL10_C SIGN_MOTION_EN
imu.enable_pedometer(False)
imu.enable_tilt(False)
imu.enable_significant_motion(False)

imu.configure_interrupt_pins(False, False, False, False, False)  # Configure interrupt pads, (active_low=False, open_drain=False, latched=False, pulsed_data_ready=False, all_on_int1=False) → None
                                                           # active-high push-pull
imu.enable_interrupt(LSM6DSLFull.SOURCE_DATA_READY_XL, 1)  # Route a source, (source, pin=1) → None
                                                           # accelerometer data ready on INT1
imu.on_interrupt(lambda status: None)                      # Subscribe to interrupts, (callback) → None
                                                           # callback receives the status int
time.sleep(0.1)
imu.off_interrupt()                                        # Unsubscribe, () → None
                                                           # stops the handler
status = imu.poll_interrupt()                              # Poll interrupt status, () → int
                                                           # SOURCE_* bit layout
imu.disable_interrupt(LSM6DSLFull.SOURCE_DATA_READY_XL, 1)  # Remove a source, (source, pin=1) → None
                                                           # clears the routing bit

ok_a, delta_a = imu.self_test_accel()                      # Run accel self-test, () → (bool, (float, float, float)) m/s²
                                                           # keep the device still
ok_g, delta_g = imu.self_test_gyro()                       # Run gyro self-test, () → (bool, (float, float, float)) rad/s
                                                           # keep the device still
print('self-test accel %s gyro %s' % (ok_a, ok_g))
imu.reset()                                                # Soft reset, () → None
                                                           # run init again by creating a new driver
