"""Demo for the VEML6075 — UV-index monitor.

Prints the device ID and settings, reads UVA, UVB, the compensation channels
and the UV index every second for 20 s with a risk band, steps through the
integration times 50–800 ms, toggles the high-dynamic setting, shows
shutdown and wake-up, takes on-demand measurements in active-force mode,
prints the UVA/UVB irradiance in W/m² and overrides the UV-index
coefficients.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.light.veml6075 import VEML6075Full, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
sensor = VEML6075Full(connection)                        # Create VEML6075 Full driver, (connection)


def risk_band(uv_index):
    if uv_index < 3:
        return 'low'
    if uv_index < 6:
        return 'moderate'
    if uv_index < 8:
        return 'high'
    if uv_index < 11:
        return 'very high'
    return 'extreme'


print('ID 0x{:04X}'.format(sensor.device_id()))          # Read the ID register, () → int
print('integration {} ms'.format(sensor.get_integration_time()))  # Integration time, () → int ms

# --- UV-index monitor ---
# Take the sensor outside or hold it under a UV lamp: UVA and UVB rise with
# the UV light, the compensation channels follow visible and infrared light
# and are subtracted before the UV index is computed.
for _ in range(20):
    result = sensor.read()                               # Read UV, () → {uva, uvb, uv_index}
    comp1, comp2 = sensor.read_comp()                    # Read compensation, () → (uvcomp1, uvcomp2)
    print('UVA {:5d}  UVB {:5d}  comp {:5d} {:5d}  UV index {:5.2f} ({})'.format(
        result['uva'], result['uvb'], comp1, comp2, result['uv_index'],
        risk_band(result['uv_index'])))
    time.sleep(1)

# --- Integration times ---
# The counts scale with the integration time; the UV index stays the same
# because the driver scales the responses with it.
for ms in (50, 100, 200, 400, 800):
    sensor.set_integration_time(ms)                      # Integration time, (milliseconds) → None
    time.sleep(ms * 1.2 / 1000)
    uva, uvb, comp1, comp2 = sensor.read_all()           # Read all channels, () → (uva, uvb, uvcomp1, uvcomp2)
    print('{:3d} ms: UVA {:5d}  UVB {:5d}  UV index {:5.2f}'.format(
        ms, uva, uvb, sensor.read_uv_index()))           # Read UV index, () → float
sensor.set_integration_time(100)

# --- Dynamic setting ---
# The high dynamic setting extends the range for bright sunlight.
for hd in (True, False):
    sensor.set_high_dynamic(hd)                          # Dynamic setting, (on) → None
    time.sleep(0.15)
    print('HD {}: UVA {:5d}  UVB {:5d}'.format(
        hd, sensor.read_uva(), sensor.read_uvb()))       # Read raw UVA / UVB, () → int counts

# --- Shutdown and wake-up ---
# In shutdown the sensor draws 0.8 µA and keeps the last results.
sensor.shutdown()                                        # Shut down, () → None
print('shut down, last UVA', sensor.read_uva())
time.sleep(1)
sensor.power_on()                                        # Power on, () → None
time.sleep(0.15)
print('awake, UVA', sensor.read_uva())

# --- Active force ---
# In active-force mode the sensor measures only when triggered, which saves
# power between readings.
sensor.set_active_force(True)                            # Active-force mode, (on) → None
for _ in range(3):
    print('triggered', sensor.trigger())                 # Trigger, () → (uva, uvb, uvcomp1, uvcomp2)
    time.sleep(1)
sensor.set_active_force(False)                           # Active-force mode, (on) → None
time.sleep(0.15)

# --- Irradiance ---
print('UVA {:.4f} W/m²  UVB {:.4f} W/m²'.format(
    sensor.read_uva_irradiance(),                        # Read UVA irradiance, () → float W/m²
    sensor.read_uvb_irradiance()))                       # Read UVB irradiance, () → float W/m²

# --- Coefficients ---
# A cover glass changes the coefficients; calibrate against a reference
# meter and set your own.
print('default UV index {:.2f}'.format(sensor.read_uv_index()))
sensor.set_compensation_coefficients(2.0, 1.2, 2.7, 1.6, 0.0016, 0.0028)
                                                         # UV-index coefficients, (a, b, c, d, uva_response, uvb_response) → None
print('custom UV index {:.2f}'.format(sensor.read_uv_index()))
