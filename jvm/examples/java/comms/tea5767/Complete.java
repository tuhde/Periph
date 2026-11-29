///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-java:1.6.1

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.comms.TEA5767Full;

public class Complete {
    public static void main(String[] args) throws Exception {
        try (var connection = new I2CConnection(1, 0x60)) {              // open I²C bus 1, device 0x60, (bus, address) → I2CConnection
            var fm = new TEA5767Full(connection, 100.0);                 // construct driver, (connection, frequencyMhz=100.0 MHz) → TEA5767Full
                                                                         // writes all five control bytes and waits for the tuning to settle

            fm.setFrequency(97.5);                                       // tune to frequency, (frequencyMhz MHz)
                                                                         // computes the PLL word and blocks until the ready flag is set
            System.out.println(fm.frequency());                          // read tuned frequency, () → double MHz
                                                                         // converts the chip's actual PLL word back to MHz

            fm.mute(true);                                               // mute/unmute, (enable)
                                                                         // enable=true mutes both channels
            fm.mute(false);

            System.out.println(fm.seek(true));                           // seek next station, (up=true) → Double MHz or null
                                                                         // autonomous search; null means the band limit was reached

            fm.configure(TEA5767Full.BAND_US_EUROPE, TEA5767Full.CLOCK_32K, true,
                    TEA5767Full.DE_EMPHASIS_50US, TEA5767Full.SSL_MID);  // configure tuner, (band, clock, highSideInjection, deEmphasis, searchStopLevel)
                                                                         // recomputes the PLL word and re-tunes to the current frequency

            fm.setMono(false);                                           // force mono/allow stereo, (enable)
                                                                         // false lets the stereo decoder work
            fm.setChannelMute(false, false);                             // mute single channels, (left, right)
                                                                         // a muted channel also forces mono
            fm.setSoftMute(true);                                        // soft mute on/off, (enable)
                                                                         // attenuates the audio as the signal gets weak
            fm.setHighCutControl(true);                                  // high cut control on/off, (enable)
                                                                         // narrows the audio bandwidth on weak signals
            fm.setStereoNoiseCancel(true);                               // stereo noise cancelling on/off, (enable)
                                                                         // blends stereo to mono on weak signals

            fm.setPort(1, false);                                        // drive software port, (port 1–2, high)
                                                                         // open-collector output; high=true releases the pin
            fm.setSearchIndicator(true);                                 // ready flag on SWPORT1, (enable)
                                                                         // SWPORT1 then goes HIGH when a tuning completes

            System.out.println(fm.isReady());                            // check ready flag, () → boolean
                                                                         // true once the last preset or search has completed
            System.out.println(fm.bandLimitReached());                   // check band limit flag, () → boolean
                                                                         // true if a search ran into the band edge
            System.out.println(fm.isStereo());                           // check stereo indicator, () → boolean
                                                                         // true if the station is received in stereo
            System.out.println(fm.signalLevel());                        // read level ADC, () → int 0–15
                                                                         // about 3 dB per step, no absolute scale
            System.out.println(fm.ifCounter());                          // read IF counter, () → int 0–127
                                                                         // about 0x37 (225 kHz) when on tune
            System.out.println(fm.readStatus());                         // read all status fields, () → TEA5767Full.Status
                                                                         // one 5-byte read: frequencyMhz, ready, bandLimit, stereo, signalLevel, ifCounter

            fm.standby(true);                                            // enter/leave standby, (enable)
                                                                         // low-current mode; the bus stays active
            Thread.sleep(1000);
            fm.standby(false);
        }
    }
}
