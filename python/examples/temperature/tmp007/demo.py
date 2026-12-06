"""Demo for the TMP007 — non-contact thermometer with alarm.

Selects four averages (1.01 s), sets the object limits to 20 °C…40 °C in
interrupt mode with only the object high/low sources enabled and prints the
object and die temperature, the sensor voltage and the status for every
conversion. An "ALERT" line is printed whenever an object limit flag is
reported. After 30 s the sensor switches to comparator mode with a 35 °C high
and 30 °C low limit (hysteresis), then powers down.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.temperature.tmp007 import TMP007Full, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
sensor = TMP007Full(connection)                          # Create TMP007 Full driver, (connection)

print('device id 0x{:04X}'.format(sensor.device_id()))   # Read device ID, () → int
print('coefficients', sensor.get_coefficients())         # Read coefficients, () → dict

# --- Four averages (1.01 s), transient correction on ---
sensor.set_conversion_rate(2)                            # Set conversion rate, (rate) → None
sensor.set_transient_correction(True)                    # Set transient correction, (enable) → None
period = sensor.conversion_time()                        # Read conversion time, () → float s
print('conversion time {} s'.format(period))

# --- Object limits 20..40 °C, interrupt mode, object high/low sources only ---
sensor.set_object_limits(20.0, 40.0)                     # Set object limits, (low, high) → None
sensor.set_die_limits(-20.0, 80.0)                       # Set die limits, (low, high) → None
sensor.set_alert_mode(False)                             # Set alert mode, (comparator) → None
sensor.enable_interrupt(TMP007Full.SOURCE_OBJECT_HIGH | TMP007Full.SOURCE_OBJECT_LOW)  # Enable interrupt sources, (source) → None
print('object limits', sensor.get_object_limits())       # Read object limits, () → (low, high) °C

# --- Monitor for 30 s ---
start = time.time()
while time.time() - start < 30:
    while not sensor.data_ready():                       # Read conversion-ready flag, () → bool
        time.sleep(0.05)
    if not sensor.data_valid():                          # Read data validity, () → bool
        print('invalid sample')
        continue
    t_obj = sensor.object_temperature()                  # Read object temperature, () → float °C
    t_die = sensor.die_temperature()                     # Read die temperature, () → float °C
    volts = sensor.sensor_voltage()                      # Read thermopile voltage, () → float V
    status = sensor.read_status()                        # Read STATUS, () → int
    print('object {:.2f} °C  die {:.2f} °C  {:.2f} µV  status 0x{:04X}'.format(t_obj, t_die, volts * 1e6, status))
    flags = sensor.poll_interrupt()                      # Poll STATUS, () → int
    if flags & TMP007Full.SOURCE_OBJECT_HIGH or status & TMP007Full.SOURCE_OBJECT_HIGH:
        print('ALERT: object above limit, {:.2f} °C'.format(t_obj))
    if flags & TMP007Full.SOURCE_OBJECT_LOW or status & TMP007Full.SOURCE_OBJECT_LOW:
        print('ALERT: object below limit, {:.2f} °C'.format(t_obj))

# --- Comparator mode: 35 °C high, 30 °C low (hysteresis) ---
sensor.set_object_limits(30.0, 35.0)                     # Set object limits, (low, high) → None
sensor.set_alert_mode(True)                              # Set alert mode, (comparator) → None
print('comparator mode, limits', sensor.get_object_limits())  # Read object limits, () → (low, high) °C
sensor.disable_interrupt(TMP007Full.SOURCE_OBJECT_HIGH | TMP007Full.SOURCE_OBJECT_LOW)  # Disable interrupt sources, (source) → None

# --- Power down, then resume and reset ---
sensor.power_down()                                      # Power down, () → None
time.sleep(1)
sensor.power_up()                                        # Power up, () → None
sensor.reset()                                           # Reset, () → None
