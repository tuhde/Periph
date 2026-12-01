from periph.connection.i2c_auto import I2CConnection
from periph.chips.gas.sgp30 import SGP30Full
import time


def label(tvoc):
    if tvoc < 220:
        return 'good'
    if tvoc < 660:
        return 'moderate'
    if tvoc < 2200:
        return 'poor'
    return 'unhealthy'


connection = I2CConnection(0x58)                                         # Create I²C connection, (addr=0x58) → Connection
sensor = SGP30Full(connection)                                           # Create SGP30 driver, read serial ID, Init_air_quality, (connection) → None

# --- Identity and self-test ---
# The serial ID and feature set identify the part. The self-test is a
# production test that disturbs the air-quality algorithm, so the algorithm
# is restarted right after it.
print('serial %012x, feature set 0x%04x' % (sensor.serial_id(), sensor.feature_set()))   # Serial ID, () → int / Feature set, () → int
print('self-test passed:', sensor.self_test())                           # Self-test (220 ms), () → bool
sensor.init_air_quality()                                                # Init_air_quality, () → None

# --- Humidity compensation ---
# The SGP30 wants absolute humidity (g/m³). Without a humidity sensor this
# demo uses a fixed 50 %RH at 25 °C; with one, feed its values every few
# seconds.
ah = sensor.set_humidity_from_rh(50.0, 25.0)                             # Humidity from RH and T, (humidity_rh, temperature_c) → float g/m³
print('absolute humidity %.2f g/m3' % ah)
sensor.set_humidity(ah)                                                  # Absolute humidity, (absolute_humidity_g_m3) → None

# --- Air-quality monitor ---
# The algorithm needs one measurement per second. The first 15 s are the
# initialisation phase and return fixed 400 ppm / 0 ppb.
start = time.time()
for second in range(60):
    r = sensor.read()                                                    # Measure air quality, () → dict {co2eq_ppm, tvoc_ppb}
    if second % 10 == 0:
        print('%2d s  CO2eq %5d ppm  TVOC %5d ppb (%s)' % (
            second, r['co2eq_ppm'], r['tvoc_ppb'], label(r['tvoc_ppb'])))
    time.sleep(max(0, start + second + 1 - time.time()))
print('single values: CO2eq %d ppm, TVOC %d ppb' % (sensor.read_co2eq(), sensor.read_tvoc()))   # CO₂eq, () → int ppm / TVOC, () → int ppb

# --- Baseline persistence ---
# The baseline holds what the algorithm learned. Save it regularly (the
# Sensirion driver integration guide recommends hourly once the sensor has
# run for 12 h) and restore it after Init_air_quality on the next start-up.
co2eq_base, tvoc_base = sensor.get_baseline()                            # Baseline, () → (co2eq, tvoc)
print('baseline CO2eq 0x%04x, TVOC 0x%04x' % (co2eq_base, tvoc_base))
sensor.set_baseline(co2eq_base, tvoc_base)                               # Restore baseline, (co2eq, tvoc) → None

# --- Raw signals ---
# H₂ and ethanol signals for verification: ln(c/c_ref) = (s_ref - s_out) / 512.
h2, ethanol = sensor.read_raw()                                          # Raw signals, () → (h2_signal, ethanol_signal)
print('raw H2 %d, ethanol %d' % (h2, ethanol))

# --- Raw command access ---
print('feature set via read_word: 0x%04x' % sensor.read_word(0x202F))    # Raw read, (command) → int
sensor.write_command(0x2061, bytes([0x0B, 0x92]))                        # Raw write, (command, data) → None
print('humidity reset to the 11.57 g/m3 default')

# --- Soft reset ---
# The general-call reset reaches every device on the bus that supports the
# general call, so it is skipped unless the SGP30 has its own bus.
DEDICATED_BUS = False
if DEDICATED_BUS:
    sensor.soft_reset(I2CConnection(0x00))                               # General-call soft reset, (general_call) → None
    print('soft reset done, algorithm restarted')
else:
    print('soft reset skipped (shared bus)')
