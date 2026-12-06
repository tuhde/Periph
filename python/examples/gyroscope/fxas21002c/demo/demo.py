from periph.connection.i2c_linux import I2CConnection
from periph.chips.gyroscope.fxas21002c import FXAS21002CFull
import math
import time

conn = I2CConnection(bus=1, addr=0x20)
gyro = FXAS21002CFull(conn)                                             # Create FXAS21002C driver, (connection)

# --- Configure for a yaw integrator at 200 Hz, ±500 dps ---
# 200 Hz gives a 5 ms integration step; ±500 dps leaves headroom for brisk
# hand rotation; LPF code 0 keeps the widest bandwidth.
gyro.configure(odr=200, full_scale=500, bandwidth=0)                    # Configure ADC, (odr Hz, full_scale dps, bandwidth 0-2, double_range) -> None

# --- Calibrate the zero-rate offset (keep the device still) ---
# Averaging 200 samples (1 s) gives the per-axis bias to subtract later.
print("Calibrating, keep the device stationary...")
sum_x = sum_y = sum_z = 0.0
for _ in range(200):
    while not gyro.data_ready():                                        # Check data ready, () -> bool
        pass
    x, y, z = gyro.gyro()                                               # Read angular rate, () -> (float, float, float) rad/s
    sum_x += x
    sum_y += y
    sum_z += z
off_x, off_y, off_z = sum_x / 200, sum_y / 200, sum_z / 200
print("offsets: x={:.5f} y={:.5f} z={:.5f} rad/s".format(off_x, off_y, off_z))

# --- Integrate yaw for 10 s, flag shakes ---
# Accumulate the offset-corrected z rate over the measured step time and print
# the angle once per second. A vector magnitude above 3 rad/s prints SHAKE.
yaw = 0.0
last = time.time()
next_print = last + 1.0
end = last + 10.0
while last < end:
    if gyro.data_ready():
        x, y, z = gyro.gyro()
        now = time.time()
        yaw += (z - off_z) * (now - last)
        last = now
        if math.sqrt(x * x + y * y + z * z) > 3.0:
            print("SHAKE")
        if now >= next_print:
            print("yaw = {:.3f} rad".format(yaw))
            next_print += 1.0

# --- Rate-threshold events ---
# Trigger at 100 dps on all axes with a 5-sample debounce and report the events
# through poll_interrupt for 5 s.
gyro.set_rate_threshold(100.0, axes='xyz', count=5, latch=True)        # Set rate threshold, (threshold_dps, axes, count, latch, clear_on_below) -> None
gyro.enable_interrupt(FXAS21002CFull.SOURCE_RATE_THRESHOLD, pin=1)     # Enable interrupt source, (source, pin 1/2) -> None
end = time.time() + 5.0
while time.time() < end:
    if gyro.poll_interrupt() & FXAS21002CFull.SOURCE_RATE_THRESHOLD:    # Read interrupt sources, () -> int
        print("rate threshold event: RT_SRC=0x{:02X}".format(gyro.read_rate_threshold()))  # Read RT_SRC (clears latch), () -> int
    time.sleep(0.05)
gyro.disable_interrupt(FXAS21002CFull.SOURCE_RATE_THRESHOLD)           # Disable interrupt source, (source) -> None

# --- Temperature and self-test ---
# The temperature sensor is 1 degC/LSB; the self-test needs a stationary device.
print("temperature:", gyro.temperature(), "degC")                       # Read temperature, () -> int °C
dx, dy, dz = gyro.self_test()                                           # Run self-test, () -> (int, int, int) count deltas
print("self-test deltas: x={} y={} z={}".format(dx, dy, dz))

# --- Drain the FIFO in circular mode ---
# Let the FIFO fill for 100 ms, then read everything it holds.
gyro.set_fifo(FXAS21002CFull.FIFO_CIRCULAR, watermark=0)                # Configure FIFO, (mode, watermark 0-32) -> None
time.sleep(0.1)
print("FIFO holds", gyro.fifo_count(), "samples")                       # Read FIFO sample count, () -> int
print("drained", len(gyro.read_fifo()), "samples")                      # Drain the FIFO, () -> list[(float, float, float)] rad/s
gyro.set_fifo(FXAS21002CFull.FIFO_OFF)
