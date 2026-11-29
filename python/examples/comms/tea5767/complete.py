from periph.connection.i2c_auto import I2CConnection
from periph.chips.comms.tea5767 import TEA5767Full
import time

connection = I2CConnection(0x60)
fm = TEA5767Full(connection, frequency_mhz=100.0)    # Create TEA5767 driver, (connection, frequency_mhz=100.0 MHz)
                                                     # writes all five control bytes and waits for the tuning to settle

fm.set_frequency(97.5)                               # Tune to frequency, (frequency_mhz MHz)
                                                     # computes the PLL word and blocks until the ready flag is set
print(fm.frequency())                                # Read tuned frequency, () → float MHz
                                                     # converts the chip's actual PLL word back to MHz

fm.mute(True)                                        # Mute/unmute, (enable)
                                                     # enable=True mutes both channels
fm.mute(False)

freq = fm.seek(up=True)                              # Seek next station, (up=True) → float MHz or None
                                                     # autonomous search; None means the band limit was reached
print(freq)

fm.configure(band=TEA5767Full.BAND_US_EUROPE, clock=TEA5767Full.CLOCK_32K,
             high_side_injection=True, de_emphasis=TEA5767Full.DE_EMPHASIS_50US,
             search_stop_level=TEA5767Full.SSL_MID)
                                                     # Configure tuner, (band, clock, high_side_injection, de_emphasis, search_stop_level)
                                                     # recomputes the PLL word and re-tunes to the current frequency

fm.set_mono(False)                                   # Force mono/allow stereo, (enable)
                                                     # False lets the stereo decoder work
fm.set_channel_mute(False, False)                    # Mute single channels, (left, right)
                                                     # a muted channel also forces mono
fm.set_soft_mute(True)                               # Soft mute on/off, (enable)
                                                     # attenuates the audio as the signal gets weak
fm.set_high_cut_control(True)                        # High cut control on/off, (enable)
                                                     # narrows the audio bandwidth on weak signals
fm.set_stereo_noise_cancel(True)                     # Stereo noise cancelling on/off, (enable)
                                                     # blends stereo to mono on weak signals

fm.set_port(1, False)                                # Drive software port, (port 1–2, high)
                                                     # open-collector output; high=True releases the pin
fm.set_search_indicator(True)                        # Ready flag on SWPORT1, (enable)
                                                     # SWPORT1 then goes HIGH when a tuning completes

print(fm.is_ready())                                 # Check ready flag, () → bool
                                                     # True once the last preset or search has completed
print(fm.band_limit_reached())                       # Check band limit flag, () → bool
                                                     # True if a search ran into the band edge
print(fm.is_stereo())                                # Check stereo indicator, () → bool
                                                     # True if the station is received in stereo
print(fm.signal_level())                             # Read level ADC, () → int 0–15
                                                     # about 3 dB per step, no absolute scale
print(fm.if_counter())                               # Read IF counter, () → int 0–127
                                                     # about 0x37 (225 kHz) when on tune
print(fm.read_status())                              # Read all status fields, () → dict
                                                     # one 5-byte read: frequency_mhz, ready, band_limit, stereo, signal_level, if_counter

fm.standby(True)                                     # Enter/leave standby, (enable)
                                                     # low-current mode; the bus stays active
time.sleep(1)
fm.standby(False)
