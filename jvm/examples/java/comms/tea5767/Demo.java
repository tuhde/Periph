///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-java:1.6.1

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.comms.TEA5767Full;

import java.util.ArrayList;
import java.util.List;

public class Demo {
    record Station(double freq, int level, boolean stereo) {}

    public static void main(String[] args) throws Exception {
        try (var connection = new I2CConnection(1, 0x60)) {              // open I²C bus 1, device 0x60, (bus, address) → I2CConnection
            var fm = new TEA5767Full(connection, 87.5);                  // construct driver, (connection, frequencyMhz=87.5 MHz) → TEA5767Full

            // --- Scan the US/Europe band from the bottom ---
            // Each seek starts one 100 kHz step above the current station and stops on
            // the next one; null means the search ran into the top of the band.
            fm.configure(TEA5767Full.BAND_US_EUROPE, TEA5767Full.CLOCK_32K, true,
                    TEA5767Full.DE_EMPHASIS_50US, TEA5767Full.SSL_MID);  // configure tuner, (band, clock, highSideInjection, deEmphasis, searchStopLevel)
            fm.setFrequency(87.5);                                       // tune to frequency, (frequencyMhz MHz)
            fm.mute(true);                                               // mute/unmute, (enable)

            List<Station> stations = new ArrayList<>();
            Double freq;
            while ((freq = fm.seek(true)) != null) {                     // seek next station, (up=true) → Double MHz or null
                // --- Let the stereo decoder lock, then log the station ---
                // The IF counter should read about 0x37 (225 kHz); counts outside
                // 0x31-0x3E hint that the search stopped beside the carrier.
                Thread.sleep(200);
                var s = fm.readStatus();                                 // read all status fields, () → TEA5767Full.Status
                String note = (s.ifCounter() >= 0x31 && s.ifCounter() <= 0x3E) ? "" : "  off-tune?";
                System.out.printf("%6.2f MHz  level %2d %-15s %-6s  IF 0x%02X%s%n", freq, s.signalLevel(),
                        "#".repeat(s.signalLevel()), s.stereo() ? "STEREO" : "mono", s.ifCounter(), note);
                stations.add(new Station(freq, s.signalLevel(), s.stereo()));
            }
            System.out.printf("%nScan complete: %d station(s) found%n", stations.size());

            // --- Play the best station: strongest level, stereo wins ties ---
            if (!stations.isEmpty()) {
                Station best = stations.get(0);
                for (Station st : stations) {
                    if (st.level() * 2 + (st.stereo() ? 1 : 0) > best.level() * 2 + (best.stereo() ? 1 : 0)) best = st;
                }
                fm.setFrequency(best.freq());                            // tune to frequency, (frequencyMhz MHz)
                fm.mute(false);                                          // mute/unmute, (enable)
                System.out.printf("Now playing %.2f MHz%n", best.freq());
            }
        }
    }
}
