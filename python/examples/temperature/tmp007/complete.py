"""Complete example for the TMP007 — exercise every method in the public API.

Constructs the Full driver, reads the temperatures, raw counts and thermopile
voltage, sets the conversion rate, transient correction, limits and alert
mode, reads and writes the calibration coefficients, handles the ALERT
interrupt, powers the sensor down and up and resets it. The power-on defaults
are restored at the end.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.temperature.tmp007 import TMP007Full, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
sensor = TMP007Full(connection)                          # Create TMP007 Full driver, (connection)
                                                         # checks DEVICE_ID == 0x0078

print('device id 0x{:04X}'.format(sensor.device_id()))   # Read device ID, () → int
                                                         # 0x0078

t_obj = sensor.object_temperature()                      # Read object temperature, () → float °C
                                                         # waits for the first conversion, TOBJ >> 2 × 0.03125
t_die = sensor.die_temperature()                         # Read die temperature, () → float °C
print('object {:.3f} °C, die {:.3f} °C'.format(t_obj, t_die))
print('raw', sensor.object_temperature_raw(),            # Read raw object count, () → int
      sensor.die_temperature_raw())                      # Read raw die count, () → int
                                                         # signed 14-bit counts, 0.03125 °C per LSB
print('voltage {:.3e} V'.format(sensor.sensor_voltage()))  # Read thermopile voltage, () → float V
                                                         # 156.25 nV per LSB
print('valid', sensor.data_valid())                      # Read data validity, () → bool
                                                         # TOBJ bit 0 (nDV) = 0
print('ready', sensor.data_ready())                      # Read conversion-ready flag, () → bool
                                                         # CRTF, cleared by the read
print('status 0x{:04X}'.format(sensor.read_status()))    # Read STATUS, () → int
                                                         # clears latched interrupt-mode flags

sensor.set_conversion_rate(1)                            # Set conversion rate, (rate) → None
                                                         # 0..7; 1 = 2 averages, 0.51 s; restarts the conversion
print('conversion time', sensor.conversion_time())       # Read conversion time, () → float s
                                                         # 0.51 s for rate 1
sensor.set_transient_correction(True)                    # Set transient correction, (enable) → None
                                                         # TC bit, enables the output filter

sensor.set_object_limits(20.0, 40.0)                     # Set object limits, (low, high) → None
                                                         # 0.5 °C resolution, -256..+255.5 °C
sensor.set_die_limits(0.0, 60.0)                         # Set die limits, (low, high) → None
print('object limits', sensor.get_object_limits())       # Read object limits, () → (low, high) °C
print('die limits', sensor.get_die_limits())             # Read die limits, () → (low, high) °C
sensor.set_alert_mode(False)                             # Set alert mode, (comparator) → None
                                                         # False = interrupt mode (flags latch until STATUS is read)

print('coefficients', sensor.get_coefficients())         # Read coefficients, () → dict
                                                         # S0, A1, A2, B0, B1, B2, C2, TC0, TC1
sensor.set_coefficients(S0=sensor.get_coefficients()['S0'])  # Write coefficients, (**coeffs) → None
                                                         # volatile registers only, the store command is not supported


def on_alert(status):
    print('ALERT status 0x{:04X}'.format(status))


sensor.enable_interrupt(TMP007Full.SOURCE_CONVERSION_READY)  # Enable interrupt source, (source) → None
                                                         # sets the source bit in STATUS_MASK and ALRTEN
sensor.on_interrupt(on_alert)                            # Subscribe to ALERT, (callback, int_pin=None) → None
                                                         # callback(status), falling edge
time.sleep(3)
print('poll 0x{:04X}'.format(sensor.poll_interrupt()))   # Poll STATUS, () → int
sensor.off_interrupt()                                   # Unsubscribe, () → None
sensor.disable_interrupt(TMP007Full.SOURCE_CONVERSION_READY)  # Disable interrupt source, (source) → None

sensor.power_down()                                      # Power down, () → None
                                                         # MOD = 0, registers keep their values
sensor.power_up()                                        # Power up, () → None
                                                         # MOD = 1, first result after one conversion time
sensor.reset()                                           # Reset, () → None
                                                         # RST bit, restores the power-on registers, re-checks DEVICE_ID
