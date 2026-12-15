from periph.connection.i2c_auto import I2CConnection
from periph.chips.comms.si4703 import Si4703Full
import time

# The chip must have been reset into 2-wire mode since power-on (see Si4703Full.reset_2wire).
connection = I2CConnection(0x10)
fm = Si4703Full(connection, frequency_mhz=100.0, volume=8)   # Create Si4703 driver, (connection, frequency_mhz=100.0, volume=8, crystal_oscillator=False)
                                                     # runs the initialization sequence and tunes to the initial frequency

fm.set_frequency(97.5)                               # Tune to frequency, (frequency_mhz) → None
                                                     # nearest channel; blocks until the tune completes
print(fm.frequency())                                # Read tuned frequency, () → float MHz

fm.set_volume(10)                                    # Set volume, (level 0–15) → None
fm.mute(False)                                       # Mute/unmute, (enable) → None

freq = fm.seek(up=True)                              # Seek next station, (up=True) → float or None
print(freq)

fm.configure(band=Si4703Full.BAND_US_EUROPE, space=Si4703Full.SPACE_100K,
             de_emphasis_us=50, seek_wrap=False)     # Configure tuner, (band, space, de_emphasis_us=50, seek_wrap=False) → None
                                                     # re-tunes to the current frequency
fm.configure_seek(threshold=25, snr=4, impulse=8)    # Set seek qualifiers, (threshold 0–127, snr 0–7, impulse 0–15) → None
fm.set_mono(False)                                   # Force mono/allow stereo, (enable) → None
fm.set_softmute(True, rate=0, attenuation=0)         # Configure soft mute, (enable, rate 0–3, attenuation 0–3) → None
fm.set_extended_volume_range(False)                  # Lower the volume range by 30 dB, (enable) → None
fm.set_stereo_blend(0)                               # Stereo/mono blend range, (range 0–3) → None
fm.set_agc(True)                                     # Enable the AGC, (enable) → None
fm.set_gpio(1, Si4703Full.GPIO_HIGH_Z)               # Configure GPIO1..3, (pin, mode) → None

print(fm.signal_strength())                          # Read RSSI, () → int dBµV 0–75
print(fm.is_stereo())                                # Check stereo indicator, () → bool
print(fm.is_station())                               # Check for a station, () → bool
print(fm.part_info())                                # Read part identification, () → (device, revision, firmware)

if fm.has_rds():                                     # Si4703 only, () → bool
    fm.enable_rds(True)                              # Enable RDS, (enable) → None
    time.sleep(1)
    print(fm.rds_synchronized())                     # Check RDS sync, () → bool
    print(fm.rds_ready())                            # Check RDS group ready, () → bool
    print(fm.read_rds_group(max_errors=2))           # Read raw RDS blocks, (max_errors=2) → tuple or None

fm.enable_interrupt(Si4703Full.SOURCE_SEEK_TUNE_COMPLETE)   # Enable GPIO2 interrupt, (source) → None
print(fm.poll_interrupt())                           # Pending sources, () → int bitmask
fm.disable_interrupt(Si4703Full.SOURCE_SEEK_TUNE_COMPLETE)  # Disable interrupt, (source) → None

fm.standby(True, audio_high_impedance=False)         # Power down, (enable, audio_high_impedance=False) → None
time.sleep(0.01)
fm.standby(False)                                    # Power up and re-tune
