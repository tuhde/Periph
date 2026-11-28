from periph.connection.i2c_auto import I2CConnection
from periph.chips.gas.scd30 import SCD30Full
import time


def classify(co2):
    if co2 < 1000:
        return 'good'
    if co2 <= 1500:
        return 'moderate'
    return 'poor'


connection = I2CConnection(0x61)                                         # Create I²C connection, (addr=0x61) → Connection
sensor = SCD30Full(connection)                                           # Create SCD30 driver, read firmware/interval, start measuring, (connection) → None

# --- Identity and settings ---
# All settings live in the module's non-volatile memory; the driver does not
# rewrite them on start-up, so this shows what earlier sessions left behind.
print('firmware %d.%d' % sensor.firmware_version())                     # Firmware version, () → (major, minor)
print('interval %d s, ASC %s, FRC %d ppm, offset %.2f K, altitude %d m' % (
    sensor.get_interval(), sensor.get_auto_calibration(),               # Measurement interval, () → int s / ASC, () → bool
    sensor.get_forced_calibration(), sensor.get_temperature_offset(),   # FRC reference, () → int ppm / Temperature offset, () → float K
    sensor.get_altitude()))                                              # Altitude compensation, () → int m

# --- Room air-quality monitor ---
# Outdoor air is about 420 ppm; above 1000 ppm a room feels stuffy, above
# 1500 ppm it should be ventilated. A sample arrives every 2 s.
end = time.time() + 30
while time.time() < end:
    r = sensor.read()                                                    # Next sample, () → dict {co2_ppm, temperature_c, humidity_rh}
    print('CO2 %4.0f ppm (%s)  %.2f C  %.1f %%RH' % (
        r['co2_ppm'], classify(r['co2_ppm']), r['temperature_c'], r['humidity_rh']))

# --- Self-heating compensation ---
# The module warms itself by a few kelvin. The offset is subtracted from the
# temperature, and the humidity is recomputed for the corrected temperature.
before = sensor.read()                                                   # Next sample, () → dict
old_offset = sensor.get_temperature_offset()                             # Temperature offset, () → float K
sensor.set_temperature_offset(old_offset + 2.0)                          # Temperature offset, (kelvin) → None
time.sleep(4)
print('offset +2 K: %.2f C -> %.2f C, %.1f %%RH -> %.1f %%RH' % (
    before['temperature_c'], sensor.read_temperature(),                 # Temperature of a fresh sample, () → float °C
    before['humidity_rh'], sensor.read_humidity()))                     # Humidity of a fresh sample, () → float %RH
sensor.set_temperature_offset(old_offset)                                # Temperature offset, (kelvin) → None

# --- Altitude and pressure compensation ---
# CO2 absorption depends on the air density. Give the altitude once, or the
# current ambient pressure (in pascals) with every start.
old_altitude = sensor.get_altitude()                                     # Altitude compensation, () → int m
sensor.set_altitude(500)                                                 # Altitude compensation, (metres) → None
print('altitude 500 m: CO2 %.0f ppm' % sensor.read_co2())                # CO₂ of a fresh sample, () → float ppm
sensor.start(95000)                                                      # Start measuring, (pressure_pa) → None
print('pressure 95000 Pa: CO2 %.0f ppm' % sensor.read_co2())             # CO₂ of a fresh sample, () → float ppm
sensor.start()                                                           # Start measuring, (pressure_pa=0) → None
sensor.set_altitude(old_altitude)                                        # Altitude compensation, (metres) → None

# --- Automatic self-calibration ---
# ASC learns the 400 ppm baseline from the lowest readings of the past days;
# the sensor must see fresh air at least once a week.
asc = sensor.get_auto_calibration()                                      # ASC, () → bool
sensor.set_auto_calibration(True)                                        # ASC, (enabled) → None
print('ASC on:', sensor.get_auto_calibration())                          # ASC, () → bool
sensor.set_auto_calibration(asc)                                         # ASC, (enabled) → None

# --- Data-ready, stop and start ---
print('data ready:', sensor.data_ready())                                # New sample available, () → bool
sensor.stop()                                                            # Stop measuring, () → None
time.sleep(3)
print('stopped, data ready:', sensor.data_ready())                       # New sample available, () → bool
sensor.start()                                                           # Start measuring, (pressure_pa=0) → None
while not sensor.data_ready():                                           # New sample available, () → bool
    time.sleep(0.1)
print('restarted:', sensor.read_measurement())                           # Current sample without waiting, () → (co2_ppm, temperature_c, humidity_rh)

# --- Slower interval ---
# A longer interval saves power; read() waits up to the interval plus 1 s.
sensor.set_interval(5)                                                   # Measurement interval, (seconds) → None
print('interval %d s: CO2 %.0f ppm' % (sensor.get_interval(), sensor.read_co2()))  # Measurement interval, () → int s / CO₂, () → float ppm
sensor.set_interval(2)                                                   # Measurement interval, (seconds) → None

# --- Forced recalibration ---
# FRC sets the current reading to a known reference concentration. Only do
# this with the sensor in reference gas (or fresh outdoor air) for at least
# 2 minutes; it is skipped here.
REFERENCE_GAS = False
if REFERENCE_GAS:
    sensor.set_forced_calibration(420)                                   # Forced recalibration, (ppm 400–2000) → None
print('FRC reference %d ppm (skipped)' % sensor.get_forced_calibration())  # FRC reference, () → int ppm

# --- Raw commands and reset ---
print('raw interval word: %d' % sensor.read_word(0x4600))                # Raw read, (command) → int
sensor.write_word(0x4600, sensor.get_interval())                         # Raw write, (command, value) → None
sensor.soft_reset()                                                      # Soft reset, () → None
print('after reset:', sensor.read())                                     # Next sample, () → dict
