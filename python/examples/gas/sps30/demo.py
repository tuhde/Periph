from periph.connection.i2c_auto import I2CConnection
from periph.chips.gas.sps30 import SPS30Full
import time

connection = I2CConnection(0x69)                                         # Create I²C connection, (addr=0x69) → Connection
sensor = SPS30Full(connection)                                           # Create SPS30 driver, start measurement, (connection) → None


def band(pm2_5):
    """Map PM2.5 (µg/m³) to a simple air-quality band."""
    if pm2_5 < 12:
        return 'good'
    if pm2_5 < 35:
        return 'moderate'
    if pm2_5 < 55:
        return 'unhealthy for sensitive groups'
    return 'unhealthy'


# --- Identity and configuration ---
# The article code doubles as the presence check; the cleaning interval is
# stored in the module (default 7 days).
print('article code  ', sensor.article_code())                           # Article code, () → str
print('serial number ', sensor.serial_number())                          # Serial number, () → str
print('cleaning every %d s' % sensor.get_cleaning_interval())            # Auto-cleaning interval, () → int s

# --- Dust monitor: 30 s of samples ---
# The constructor started the measurement; the fan needs < 8 s before the
# values are valid. One sample per second, printed every 2 s.
sensor.start()                                                           # Start measurement, () → None
start = time.time()
while time.time() - start < 30:
    v = sensor.read_all()                                                # All ten values, () → dict µg/m³, 1/cm³, µm
    print('PM1.0 %5.1f  PM2.5 %5.1f  PM4.0 %5.1f  PM10 %5.1f ug/m3  size %.2f um  -> %s' % (
        v['pm1_0'], v['pm2_5'], v['pm4_0'], v['pm10'], v['typical_size_um'], band(v['pm2_5'])))
    time.sleep(1)
    print('mass only:', sensor.read())                                   # Mass concentrations, () → dict µg/m³

# --- Particle counts ---
# The number-concentration bins are cumulative: nc2_5 counts every particle
# from 0.3 µm to 2.5 µm, so the values never decrease from left to right.
n = sensor.read_number_concentration()                                   # Number concentrations, () → dict 1/cm³
print('per cm3: <0.5 %.1f  <1.0 %.1f  <2.5 %.1f  <4.0 %.1f  <10 %.1f' % (
    n['nc0_5'], n['nc1_0'], n['nc2_5'], n['nc4_0'], n['nc10']))

# --- Manual fan cleaning ---
# The fan runs at full speed for 10 s and the values are not updated; the
# driver blocks for that time, so no output is printed meanwhile.
print('fan cleaning (10 s) ...')
sensor.start_fan_cleaning()                                              # Manual fan cleaning, () → None
while not sensor.data_ready():                                           # Data-ready flag, () → bool
    time.sleep(0.2)
print('after cleaning:', sensor.read())                                  # Mass concentrations, () → dict µg/m³

# --- Auto-cleaning interval ---
# PERMANENT WRITE: the interval lives in non-volatile memory, so it is set
# to 4 days and restored right away. A read returns the old value until the
# next start or reset.
old = sensor.get_cleaning_interval()                                     # Auto-cleaning interval, () → int s
sensor.set_cleaning_interval(4 * 24 * 3600)                              # Set auto-cleaning interval, (seconds) → None
sensor.set_cleaning_interval(old)                                        # Set auto-cleaning interval, (seconds) → None
print('cleaning interval restored to %d s' % old)

# --- Raw pointer access ---
# read_word / write_command handle the CRCs; here the data-ready flag and a
# Stop Measurement command.
print('raw data-ready word:', sensor.read_word(0x0202).hex())            # Raw read, (pointer) → bytes
sensor.write_command(0x0104)                                             # Raw write, (pointer, data=b'') → None

# --- Idle mode and reset ---
# Stopped, the module draws < 8 mA and the fan rests; the data-ready flag
# stays clear. reset() returns to the power-on state (Idle mode).
sensor.stop()                                                            # Stop measurement, () → None
time.sleep(2)
print('data ready while idle:', sensor.data_ready())                     # Data-ready flag, () → bool
sensor.reset()                                                           # Software reset, () → None
print('reset done, module idle')
