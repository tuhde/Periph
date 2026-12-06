from periph.connection.i2c_linux import I2CConnection
from periph.chips.gyroscope.fxas21002c import FXAS21002CFull

conn = I2CConnection(bus=1, addr=0x20)
gyro = FXAS21002CFull(conn)                                             # Create FXAS21002C driver, (connection)

gyro.configure(odr=200, full_scale=500, bandwidth=0, double_range=False)  # Configure ADC, (odr Hz, full_scale dps, bandwidth 0-2, double_range) -> None
# sets ODR=200 Hz, full scale=±500 dps, LPF widest, FS_DOUBLE off

gyro.set_high_pass(True, cutoff=1)                                      # Set high-pass filter, (enable, cutoff 0-3) -> None
# enables the HPF with cutoff code 1

gyro.set_fifo(FXAS21002CFull.FIFO_CIRCULAR, watermark=16)               # Configure FIFO, (mode='off'/'circular'/'stop', watermark 0-32) -> None
# circular buffer with a watermark flag at 16 samples

gyro.set_rate_threshold(100.0, axes='xyz', count=5, latch=True)         # Set rate threshold, (threshold_dps, axes, count, latch, clear_on_below) -> None
# flags |rate| above 100 dps on any axis for 5 samples, latched

gyro.set_interrupt_pin(active_high=False, open_drain=False)             # Set INT pin electrical mode, (active_high, open_drain) -> None
# INT pins active-low push-pull

gyro.enable_interrupt(FXAS21002CFull.SOURCE_RATE_THRESHOLD, pin=1)      # Enable interrupt source, (source, pin 1/2) -> None
# routes the rate-threshold event to INT1

gyro.set_wrap_to_one(False)                                             # Set auto-increment wrap, (enable) -> None
# register pointer wraps to STATUS after OUT_Z_LSB

print("WHO_AM_I: 0x{:02X}".format(gyro.who_am_i()))                     # Read WHO_AM_I, () -> int
# returns 0xD7

print("temperature:", gyro.temperature(), "degC")                       # Read temperature, () -> int °C
print("status: 0x{:02X}".format(gyro.read_status()))                    # Read DR_STATUS, () -> int

while True:
    if gyro.data_ready():                                               # Check data ready, () -> bool
        x, y, z = gyro.gyro()                                           # Read angular rate, () -> (float, float, float) rad/s
        dx, dy, dz = gyro.gyro_dps()                                    # Read angular rate, () -> (float, float, float) deg/s
        rx, ry, rz = gyro.gyro_raw()                                    # Read raw counts, () -> (int, int, int)
        print("rad/s=({:.3f},{:.3f},{:.3f}) dps=({:.1f},{:.1f},{:.1f}) raw=({},{},{})".format(
            x, y, z, dx, dy, dz, rx, ry, rz))
        if gyro.fifo_count() >= 16:                                     # Read FIFO sample count, () -> int
            samples = gyro.read_fifo()                                  # Drain the FIFO, () -> list[(float, float, float)] rad/s
            print("FIFO: {} samples".format(len(samples)))
        flags = gyro.poll_interrupt()                                   # Read interrupt sources, () -> int
        if flags & FXAS21002CFull.SOURCE_RATE_THRESHOLD:
            print("rate threshold: 0x{:02X}".format(gyro.read_rate_threshold()))  # Read RT_SRC (clears latch), () -> int
