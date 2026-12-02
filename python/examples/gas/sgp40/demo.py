from periph.connection.i2c_auto import I2CConnection
from periph.chips.gas.sgp40 import SGP40Full
import time

connection = I2CConnection(0x59)                                         # Create I²C connection, (addr=0x59) → Connection
sensor = SGP40Full(connection)                                           # Create SGP40 driver, read serial number, (connection) → None

# --- Identity and self-test ---
print('serial %012x' % sensor.serial_number())                           # Serial number, () → int
print('self-test passed:', sensor.self_test())                           # Self-test (320 ms), () → bool


def run(seconds, note):
    """Sample once per second; the Gas Index Algorithm assumes that cadence."""
    print('--- %s ---' % note)
    start = time.time()
    for second in range(seconds):
        r = sensor.read()                                                # Measure VOC signal, () → dict {voc_raw, voc_index}
        if second % 5 == 0:
            print('%3d s  raw %5d  VOC index %3d' % (second, r['voc_raw'], r['voc_index']))
        time.sleep(max(0, start + second + 1 - time.time()))


# --- VOC index monitor ---
# The VOC Index stays 0 during the 45 s blackout, then settles around 100 in
# clean indoor air. 90 s with the default compensation (50 %RH, 25 °C).
run(90, 'default compensation')

# --- Live compensation ---
# Feed the values of a humidity sensor (fixed numbers here) for accurate results.
sensor.set_compensation(40.0, 22.0)                                      # Store compensation, (humidity_rh, temperature_c) → None
print('raw with live compensation:', sensor.read_raw())                  # Raw signal, (humidity_rh=None, temperature_c=None) → int
print('raw with explicit values:', sensor.read_raw(60.0, 24.0))          # Raw signal, (humidity_rh, temperature_c) → int
print('index:', sensor.read_voc_index())                                 # VOC Index, (humidity_rh=None, temperature_c=None) → int

# --- VOC event ---
# Hold a marker pen or an alcohol wipe near the sensor: the raw signal drops
# and the VOC Index rises well above 100.
run(30, 'VOC event: bring a marker pen near the sensor')

# --- Back to defaults, heater off and on ---
sensor.set_compensation(None, None)                                      # Default compensation, (humidity_rh, temperature_c) → None
sensor.heater_off()                                                      # Heater off, () → None
time.sleep(2)
print('after heater off, the next read restarts the hotplate:', sensor.read())   # Measure VOC signal, () → dict

# --- Algorithm reset ---
sensor.reset_algorithm()                                                 # Reset the algorithm, () → None
run(50, 'after reset_algorithm: the blackout restarts (index 0 for 45 s)')

# --- Raw command access ---
print('serial via read_word: 0x%04x' % sensor.read_word(0x3682))         # Raw read, (command) → int
sensor.write_command(0x3615)                                             # Raw write, (command, data) → None
print('heater switched off via write_command')

# --- Soft reset ---
# The general-call reset reaches every device on the bus that supports the
# general call, so it is skipped unless the SGP40 has its own bus.
DEDICATED_BUS = False
if DEDICATED_BUS:
    sensor.soft_reset(I2CConnection(0x00))                               # General-call soft reset, (general_call) → None
    print('soft reset done, algorithm cleared')
else:
    print('soft reset skipped (shared bus)')
