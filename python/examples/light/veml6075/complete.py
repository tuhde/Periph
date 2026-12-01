"""Complete example for the VEML6075 — exercise every method in the public API.

Reads the UV index and the raw channels, the compensation channels and the
irradiance, sets the integration time and the dynamic setting, shuts the
sensor down and powers it on, takes an active-force measurement, overrides
the UV-index coefficients and reads the device ID.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.light.veml6075 import VEML6075Full, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
sensor = VEML6075Full(connection)                        # Create VEML6075 Full driver, (connection)
                                                         # checks ID 0x0026, 100 ms, continuous, on

print(hex(sensor.device_id()))                           # Read the ID register, () → int
                                                         # low byte 0x26 for the VEML6075
print(sensor.read())                                     # Read UV, () → {uva, uvb, uv_index}
                                                         # raw counts and the compensated UV index
print(sensor.read_uva())                                 # Read raw UVA, () → int counts
                                                         # UVA_DATA, 0–65535
print(sensor.read_uvb())                                 # Read raw UVB, () → int counts
                                                         # UVB_DATA, 0–65535
print(sensor.read_comp())                                # Read compensation, () → (uvcomp1, uvcomp2)
                                                         # visible and infrared response
print(sensor.read_all())                                 # Read all channels, () → (uva, uvb, uvcomp1, uvcomp2)
                                                         # the four raw counts
print(sensor.read_uv_index())                            # Read UV index, () → float
                                                         # visible/IR contribution subtracted
print(sensor.read_uva_irradiance())                      # Read UVA irradiance, () → float W/m²
                                                         # 0.93 counts per µW/cm² at 50 ms, uncompensated
print(sensor.read_uvb_irradiance())                      # Read UVB irradiance, () → float W/m²
                                                         # 2.1 counts per µW/cm² at 50 ms, uncompensated

sensor.set_integration_time(200)                         # Integration time, (milliseconds 50/100/200/400/800) → None
                                                         # longer = more counts per µW/cm²
print(sensor.get_integration_time())                     # Integration time, () → int ms
                                                         # read back from UV_CONF
sensor.set_high_dynamic(True)                            # Dynamic setting, (on) → None
                                                         # HD = 1 extends the range
sensor.set_high_dynamic(False)                           # Dynamic setting, (on) → None
                                                         # back to the normal dynamic setting
time.sleep(0.25)

sensor.shutdown()                                        # Shut down, () → None
                                                         # SD = 1, 0.8 µA, last results kept
sensor.power_on()                                        # Power on, () → None
                                                         # SD = 0; wait one integration time
time.sleep(0.25)

sensor.set_active_force(True)                            # Active-force mode, (on) → None
                                                         # measure only on trigger
print(sensor.trigger())                                  # Trigger, () → (uva, uvb, uvcomp1, uvcomp2)
                                                         # one measurement, waits one integration time
sensor.set_active_force(False)                           # Active-force mode, (on) → None
                                                         # back to continuous measurement

sensor.set_compensation_coefficients(2.22, 1.33, 2.95, 1.74, 0.001461, 0.002591)
                                                         # UV-index coefficients, (a, b, c, d, uva_response, uvb_response) → None
                                                         # defaults for the open-air sensor at 100 ms
