from periph.connection.i2c_auto import I2CConnection
from periph.chips.imu.lsm6dsl import LSM6DSLFull
import math
import time

connection = I2CConnection(0x6A)
imu = LSM6DSLFull(connection)                              # Create LSM6DSL driver, (connection) → None

# --- Built-in self-tests ---
# The self-tests need the board lying still; the driver is re-created
# afterwards so the sensors return to their default configuration.
ok, _ = imu.self_test_accel()                              # Run accel self-test, () → (bool, (float, float, float)) m/s²
print('accel self-test:', 'PASS' if ok else 'FAIL')
ok, _ = imu.self_test_gyro()                               # Run gyro self-test, () → (bool, (float, float, float)) rad/s
print('gyro self-test:', 'PASS' if ok else 'FAIL')
imu = LSM6DSLFull(connection)                              # Create LSM6DSL driver, (connection) → None

# --- Configure ±4 g / ±500 dps at 416 Hz ---
# 416 Hz suits tap detection; the gyroscope LPF1 keeps the noise
# bandwidth down and the timestamp counts in 6.4 ms steps.
imu.configure_accel(full_scale=1, odr=6)                   # Configure accelerometer, (full_scale=0, odr=4, low_power=False) → None
imu.configure_gyro(full_scale=2, odr=6)                    # Configure gyroscope, (full_scale=1, odr=4, low_power=False) → None
imu.configure_gyro_filters(lpf1=True, bandwidth=1)         # Configure gyro filters, (lpf1=False, bandwidth=0, high_pass=False, hp_cutoff=0) → None
imu.enable_timestamp(True)                                 # Enable timestamp, (enabled=True, high_resolution=False) → None

# --- Motion events ---
# Steps, single/double taps, free fall and orientation changes are all
# read back through poll_interrupt(); the latched flags clear on read.
imu.configure_pedometer()                                  # Configure pedometer, (threshold=16, …) → None
imu.enable_pedometer(True)                                 # Enable pedometer, (enabled=True) → None
imu.configure_tap(threshold_g=1.0)                         # Configure tap, (threshold_g=1.0, axes=0b111, …) → None
imu.configure_free_fall()                                  # Configure free fall, (threshold_mg=312, duration=3) → None
imu.configure_orientation()                                # Configure orientation, (threshold_deg=80, four_d=False) → None
imu.configure_interrupt_pins(latched=True)                 # Configure interrupt pads, (active_low=False, …) → None

# --- Stream into the FIFO ---
# Continuous mode with a watermark of 60 words is drained once per second;
# with both sensors undecimated every sample is a 6-word set (gyro XYZ, accel XYZ).
imu.configure_fifo(mode=6, odr=4, watermark=60)            # Configure FIFO, (mode=6, odr=4, …) → None
time.sleep(0.2)

start = time.time()
last_fifo = start
while time.time() - start < 60:
    ready = imu.data_ready()                               # Check for new data, () → (bool, bool, bool)
    if ready[0] and ready[1]:
        (ax, ay, az), (gx, gy, gz), temp = imu.read_all()  # Read one coherent sample, () → ((float, float, float), (float, float, float), float) m/s², rad/s, °C
        roll = math.degrees(math.atan2(ay, az))
        pitch = math.degrees(math.atan2(-ax, math.sqrt(ay * ay + az * az)))
        mag = math.sqrt(gx * gx + gy * gy + gz * gz)
        print('roll %6.1f pitch %6.1f |gyro| %.3f rad/s  %.1f C  steps %d' % (
            roll, pitch, mag, temp, imu.step_count()))     # Read step count, () → int
    status = imu.poll_interrupt()                          # Poll interrupt status, () → int
    if status & (LSM6DSLFull.SOURCE_SINGLE_TAP | LSM6DSLFull.SOURCE_DOUBLE_TAP):
        taps, axes, negative = imu.tap_status()            # Read tap event, () → (int, int, bool)
        print('TAP %s on axis mask %d' % ('double' if status & LSM6DSLFull.SOURCE_DOUBLE_TAP else 'single', axes))
    if status & LSM6DSLFull.SOURCE_FREE_FALL:
        print('FREE FALL')
    if status & LSM6DSLFull.SOURCE_ORIENTATION:
        print('orientation 0x%02X' % imu.orientation())    # Read orientation, () → int
    if time.time() - last_fifo >= 1.0:
        last_fifo = time.time()
        pattern = imu.fifo_pattern()                       # Read FIFO pattern, () → int
        n = imu.fifo_count()                               # Read FIFO fill, () → int words
        data = imu.read_fifo()                             # Drain the FIFO, (words=None) → bytes
        print('FIFO: %d words (%d bytes), pattern %d, %d sets, t=%d' % (
            n, len(data), pattern, len(data) // 12, imu.timestamp()))  # Read timestamp, () → int
    time.sleep(0.1)
