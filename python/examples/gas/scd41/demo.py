from periph.connection.i2c_auto import I2CConnection
from periph.chips.gas.scd41 import SCD41Full
import time


def classify(co2):
    if co2 < 1000:
        return 'good'
    if co2 <= 1500:
        return 'moderate'
    return 'poor'


connection = I2CConnection(0x62)                                         # Create I²C connection, (addr=0x62) → Connection
sensor = SCD41Full(connection)                                           # Create SCD41 driver, stop, read serial, start periodic, (connection) → None

# --- Identity and settings ---
# Settings live in RAM until persist_settings(); after power-up they are the
# EEPROM values (factory: offset 4 K, altitude 0 m, ASC on).
print('serial %012x' % sensor.serial_number())                          # Serial number, () → int
print('offset %.2f K, altitude %d m, ASC %s' % (
    sensor.get_temperature_offset(), sensor.get_altitude(),             # Temperature offset, () → float K / Altitude, () → int m
    sensor.get_auto_calibration()))                                      # ASC, () → bool

# --- Room air-quality monitor ---
# Outdoor air is about 420 ppm; above 1000 ppm a room feels stuffy, above
# 1500 ppm it should be ventilated. A sample arrives every 5 s.
end = time.time() + 30
while time.time() < end:
    r = sensor.read()                                                    # Next sample, () → dict {co2_ppm, temperature_c, humidity_rh}
    print('CO2 %4.0f ppm (%s)  %.2f C  %.1f %%RH' % (
        r['co2_ppm'], classify(r['co2_ppm']), r['temperature_c'], r['humidity_rh']))

# --- Self-heating compensation ---
# The offset is subtracted from the temperature and the humidity is
# recomputed; CO2 is not affected. Every setting change costs one sample
# because the sensor has to be stopped (500 ms) and restarted.
before = sensor.read()                                                   # Next sample, () → dict
old_offset = sensor.get_temperature_offset()                             # Temperature offset, () → float K
sensor.set_temperature_offset(old_offset + 4.0)                          # Temperature offset, (kelvin) → None
print('offset +4 K: %.2f C -> %.2f C, %.1f %%RH -> %.1f %%RH' % (
    before['temperature_c'], sensor.read_temperature(),                 # Temperature of a fresh sample, () → float °C
    before['humidity_rh'], sensor.read_humidity()))                     # Humidity of a fresh sample, () → float %RH
sensor.set_temperature_offset(old_offset)                                # Temperature offset, (kelvin) → None

# --- Altitude and pressure compensation ---
# CO2 absorption depends on the air density. Give the altitude once (idle
# only), or feed the current ambient pressure in pascals at any time.
old_altitude = sensor.get_altitude()                                     # Altitude, () → int m
sensor.set_altitude(500)                                                 # Altitude, (metres) → None
print('altitude 500 m: CO2 %.0f ppm' % sensor.read_co2())                # CO₂ of a fresh sample, () → float ppm
sensor.set_ambient_pressure(95000)                                       # Ambient pressure, (pressure_pa) → None
print('pressure 95000 Pa: CO2 %.0f ppm' % sensor.read_co2())             # CO₂ of a fresh sample, () → float ppm
sensor.set_altitude(old_altitude)                                        # Altitude, (metres) → None

# --- Data-ready ---
print('data ready:', sensor.data_ready())                                # New sample available, () → bool
while not sensor.data_ready():                                           # New sample available, () → bool
    time.sleep(0.1)
print('sample:', sensor.read_measurement())                              # Sample without waiting, () → (co2_ppm, temperature_c, humidity_rh)

# --- Low-power periodic mode ---
# About one sample every 30 s at 3.2 mA instead of 15 mA average.
sensor.stop_periodic()                                                   # Stop measuring, () → None
sensor.start_low_power_periodic()                                        # Low-power periodic mode, () → None
print('low power:', sensor.read())                                       # Next sample, () → dict
sensor.start_periodic()                                                  # Standard periodic mode, () → None

# --- Single-shot mode ---
# The SCD41 can also measure on demand: the sensor idles between shots, which
# is how battery devices reach 0.45 mA average with one shot every 5 minutes.
# A CO2 shot takes 5 s, a temperature/humidity-only shot 50 ms. The first two
# readings after power-up are less accurate and are discarded.
periodic = sensor.read()                                                 # Next sample, () → dict
sensor.stop_periodic()                                                   # Stop measuring, () → None
for _ in range(2):
    sensor.measure_single_shot()                                         # Single-shot measurement, () → (co2_ppm, temperature_c, humidity_rh)
co2, t, rh = sensor.measure_single_shot()                                # Single-shot measurement, () → (co2_ppm, temperature_c, humidity_rh)
print('single shot: CO2 %.0f ppm, %.2f C, %.1f %%RH (periodic: %.0f ppm, %.2f C, %.1f %%RH)' % (
    co2, t, rh, periodic['co2_ppm'], periodic['temperature_c'], periodic['humidity_rh']))
t, rh = sensor.measure_single_shot_rht_only()                            # Single-shot T/RH only, () → (temperature_c, humidity_rh)
print('RHT-only shot: %.2f C, %.1f %%RH' % (t, rh))
sensor.start_periodic()                                                  # Standard periodic mode, () → None

# --- Automatic self-calibration ---
# ASC learns the 400 ppm baseline from the lowest readings of the past
# week; in rooms that never see fresh air, disable it and use FRC.
asc = sensor.get_auto_calibration()                                      # ASC, () → bool
sensor.set_auto_calibration(False)                                       # ASC, (enabled) → None
print('ASC off:', not sensor.get_auto_calibration())                     # ASC, () → bool
sensor.set_auto_calibration(asc)                                         # ASC, (enabled) → None

# --- Persisting settings ---
# Settings are lost at power-off unless stored; the EEPROM endures at least
# 2000 writes, so this is skipped by default.
PERSIST = False
if PERSIST:
    sensor.persist_settings()                                            # Store settings in the EEPROM, () → None
print('persist_settings skipped')

# --- Forced recalibration ---
# FRC sets the current reading to a known reference concentration. Only do
# this after > 3 minutes in reference gas (or fresh outdoor air); skipped.
REFERENCE_GAS = False
if REFERENCE_GAS:
    print('FRC correction %d ppm' % sensor.force_recalibration(420))     # Forced recalibration, (ppm) → int ppm
print('forced recalibration skipped')
FACTORY_RESET = False
if FACTORY_RESET:
    sensor.factory_reset()                                               # Factory reset, () → None

# --- Self test, raw access and reinit ---
print('self test ok:', sensor.self_test())                               # Self test (10 s), () → bool
print('raw data-ready word: 0x%04x' % sensor.read_word(0xE4B8))          # Raw read, (command) → int
sensor.write_word(0xE000, 1013)                                          # Raw write, (command, value) → None
sensor.reinit()                                                          # Reload settings from the EEPROM, () → None
print('after reinit:', sensor.read())                                    # Next sample, () → dict
