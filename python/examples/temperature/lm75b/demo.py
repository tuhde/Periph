"""Demo for the LM75B — thermal watchdog.

Reads the temperature once per second with Tos at 30 °C and Thyst at 28 °C,
fault queue 2 and the OS output in interrupt mode, and prints the OS state
from poll_interrupt() — warm the sensor with a finger to trigger it. Then
shows shutdown()/wake() and restores the defaults (Tos 80 °C, Thyst 75 °C).
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.temperature.lm75b import LM75BFull, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
sensor = LM75BFull(connection)                           # Create LM75B Full driver, (connection)

# --- Thermal watchdog: Tos 30 °C, Thyst 28 °C, fault queue 2, interrupt mode ---
sensor.set_tos(30.0)                                     # Set Tos, (celsius) → None
sensor.set_thyst(28.0)                                   # Set Thyst, (celsius) → None
sensor.set_fault_queue(2)                                # Set fault queue, (count) → None
sensor.set_os_mode(True)                                 # Set OS mode, (interrupt) → None
print('Tos {} °C, Thyst {} °C'.format(sensor.get_tos(), sensor.get_thyst()))  # Read Tos, () → float °C; Read Thyst, () → float °C
print('warm the sensor with a finger ...')
for _ in range(30):
    t = sensor.read_temperature()                        # Read temperature, () → float °C
    os_active = sensor.poll_interrupt()                  # Poll the OS model, () → bool
    print('{:.3f} °C  OS {}'.format(t, 'ACTIVE' if os_active else 'inactive'))
    time.sleep(1)

# --- Shutdown and wake ---
sensor.shutdown()                                        # Shut down, () → None
print('shutdown', sensor.is_shutdown())                  # Read shutdown state, () → bool
time.sleep(2)
print('frozen {:.3f} °C'.format(sensor.read_temperature()))  # Read temperature, () → float °C
sensor.wake()                                            # Wake, () → None
time.sleep(0.1)
print('awake {:.3f} °C'.format(sensor.read_temperature()))   # Read temperature, () → float °C

# --- Restore the power-on defaults ---
sensor.write_config(0x00)                                # Write Conf, (value) → None
sensor.set_tos(80.0)                                     # Set Tos, (celsius) → None
sensor.set_thyst(75.0)                                   # Set Thyst, (celsius) → None
