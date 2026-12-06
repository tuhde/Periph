"""Demo for the STDS75 — thermal watchdog.

Reads the temperature once per conversion time at 9, 10, 11 and 12 bit, then once per second with TOS at 30 °C and THYS at 28 °C,
fault tolerance 2 and the OS output in interrupt mode, and prints the alert state
from poll_interrupt() — warm the sensor with a finger to trigger it. Then
shows shutdown()/wake() and restores the defaults (TOS 80 °C, THYS 75 °C).
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.temperature.stds75 import STDS75Full, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
sensor = STDS75Full(connection)                           # Create STDS75 Full driver, (connection)

# --- Power-on configuration ---
print('config 0x{:02X}'.format(sensor.read_config()))    # Read CONF, () → int
print('TOS {} °C, THYS {} °C'.format(sensor.get_tos(), sensor.get_thys()))  # Read TOS, () → float °C; Read THYS, () → float °C

# --- One reading per conversion time at 9, 10, 11 and 12 bit ---
for bits in (9, 10, 11, 12):
    sensor.set_resolution(bits)                          # Set resolution, (bits) → None
    wait = sensor.conversion_time()                      # Read conversion time, () → float s
    start = time.time()
    time.sleep(wait)
    t = sensor.read_temperature()                        # Read temperature, () → float °C
    print('{} bit  {:.4f} °C  after {:.2f} s'.format(sensor.get_resolution(), t, time.time() - start))  # Read resolution, () → int
print('raw', sensor.read_raw())                          # Read raw value, () → int
sensor.set_resolution(9)                                 # Set resolution, (bits) → None
# --- Resolution sweep (9-12 bit, one reading per conversion time), then thermal watchdog: TOS 30 °C, THYS 28 °C, fault tolerance 2, interrupt mode ---
sensor.set_tos(30.0)                                     # Set TOS, (celsius) → None
sensor.set_thys(28.0)                                   # Set THYS, (celsius) → None
sensor.set_fault_tolerance(2)                                # Set fault tolerance, (count) → None
sensor.set_thermostat_mode(True)                                 # Set thermostat mode, (interrupt) → None
print('TOS {} °C, THYS {} °C'.format(sensor.get_tos(), sensor.get_thys()))  # Read TOS, () → float °C; Read THYS, () → float °C
print('warm the sensor with a finger ...')
for _ in range(30):
    t = sensor.read_temperature()                        # Read temperature, () → float °C
    alert_active = sensor.poll_interrupt()                  # Poll the alert model, () → bool
    print('{:.3f} °C  OS {}'.format(t, 'ACTIVE' if alert_active else 'inactive'))
    time.sleep(1)

# --- Shutdown and wake ---
sensor.shutdown()                                        # Shut down, () → None
print('shutdown', sensor.is_shutdown())                  # Read shutdown state, () → bool
time.sleep(2)
print('frozen {:.3f} °C'.format(sensor.read_temperature()))  # Read temperature, () → float °C
sensor.wake()                                            # Wake, () → None
time.sleep(0.2)
print('awake {:.3f} °C'.format(sensor.read_temperature()))   # Read temperature, () → float °C

# --- Restore the power-on defaults ---
sensor.write_config(0x00)                                # Write CONF, (value) → None
sensor.set_tos(80.0)                                     # Set TOS, (celsius) → None
sensor.set_thys(75.0)                                   # Set THYS, (celsius) → None
