from periph.connection.i2c_auto import I2CConnection
from periph.chips.comms.tea5767 import TEA5767Full
import time

connection = I2CConnection(0x60)
fm = TEA5767Full(connection, frequency_mhz=87.5)     # Create TEA5767 driver, (connection, frequency_mhz=87.5 MHz)

# --- Scan the US/Europe band from the bottom ---
# Each seek starts one 100 kHz step above the current station and stops on the
# next one; a None result means the search ran into the top of the band.
fm.configure(band=TEA5767Full.BAND_US_EUROPE)        # Configure tuner, (band, clock, high_side_injection, de_emphasis, search_stop_level)
fm.set_frequency(87.5)                               # Tune to frequency, (frequency_mhz MHz)
fm.mute(True)                                        # Mute/unmute, (enable)

stations = []
while True:
    freq = fm.seek(up=True)                          # Seek next station, (up=True) → float MHz or None
    if freq is None:
        break

    # --- Let the stereo decoder lock, then log the station ---
    # The IF counter should read about 0x37 (225 kHz); counts outside
    # 0x31-0x3E hint that the search stopped beside the carrier.
    time.sleep(0.2)
    s = fm.read_status()                             # Read all status fields, () → dict
    bar = '#' * s['signal_level']
    mode = 'STEREO' if s['stereo'] else 'mono'
    note = '' if 0x31 <= s['if_counter'] <= 0x3E else '  off-tune?'
    print('{:6.2f} MHz  level {:2d} {:15s} {:6s}  IF 0x{:02X}{}'.format(
        freq, s['signal_level'], bar, mode, s['if_counter'], note))
    stations.append((s['signal_level'], s['stereo'], freq))

print()
print('Scan complete: {} station(s) found'.format(len(stations)))

# --- Play the best station: strongest level, stereo wins ties ---
if stations:
    level, stereo, best = max(stations)
    fm.set_frequency(best)                           # Tune to frequency, (frequency_mhz MHz)
    fm.mute(False)                                   # Mute/unmute, (enable)
    print('Now playing {:.2f} MHz'.format(best))
