from periph.connection.i2c_auto import I2CConnection
from periph.chips.comms.si4703 import Si4703Full
import time

# The chip must have been reset into 2-wire mode since power-on (see Si4703Full.reset_2wire).
connection = I2CConnection(0x10)
fm = Si4703Full(connection, frequency_mhz=87.5, volume=10)

# --- FM band scanner ---
# Tune to the bottom of the band, then seek upward until the band limit
# (SKMODE=1, the default, makes seek() return None there).
fm.set_frequency(87.5)                               # Tune to frequency, (frequency_mhz) → None
if fm.has_rds():                                     # Si4703 only, () → bool
    fm.enable_rds(True)                              # Enable RDS, (enable) → None

stations = []
while True:
    freq = fm.seek(up=True)                          # Seek next station, (up=True) → float or None
    if freq is None:
        break
    rssi = fm.signal_strength()                      # Read RSSI, () → int dBµV
    stereo = 'stereo' if fm.is_stereo() else 'mono'  # Check stereo indicator, () → bool

    # Program service name: group types 0A/0B carry 8 characters, two per
    # segment, addressed by block B bits 1:0. Collect for up to 3 s.
    name = None
    if fm.has_rds():
        chars = [None] * 8
        start = time.time()
        while time.time() - start < 3 and None in chars:
            group = fm.read_rds_group()              # Read raw RDS blocks, () → tuple or None
            if group is not None:
                _, block_b, _, block_d = group
                if block_b >> 12 == 0:
                    seg = block_b & 0x03
                    chars[seg * 2] = chr(block_d >> 8)
                    chars[seg * 2 + 1] = chr(block_d & 0xFF)
            time.sleep(0.04)
        if None not in chars:
            name = ''.join(chars).strip()
    print('{:6.2f} MHz  RSSI={:3d}  {}  {}'.format(freq, rssi, stereo, name or '(no RDS name)'))
    stations.append((freq, rssi))

if stations:
    best = max(stations, key=lambda s: s[1])
    fm.set_volume(0)                                 # Set volume, (level 0–15) → None
    fm.set_frequency(best[0])
    for level in range(0, 11):                       # Fade in the strongest station
        fm.set_volume(level)
        time.sleep(0.2)
    print('Strongest: {:.2f} MHz'.format(best[0]))

fm.standby(True)                                     # Power down, (enable, audio_high_impedance=False) → None
