///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-java:${periph.version:RELEASE}

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.comms.Si4703Full;

/**
 * FM band scanner: seeks upward from the bottom of the band to the band limit and, for each
 * station, prints frequency, RSSI and mono/stereo; on a Si4703 it collects RDS group 0A/0B for up
 * to 3 s and prints the 8-character station name. Then fades in the strongest station and powers down.
 */
public class Demo {
    public static void main(String[] args) throws Exception {
        try (var connection = new I2CConnection(1, 0x10)) {              // open I²C bus 1, device 0x10, (bus, address) → I2CConnection
            var fm = new Si4703Full(connection, 87.5, 10, false);        // construct driver, (connection, frequencyMhz=87.5, volume=10, crystalOscillator=false) → Si4703Full
            if (fm.hasRds()) {
                fm.enableRds(true);                                      // enable RDS, (enable)
            }

            double bestFreq = 0;
            int bestRssi = -1;
            while (true) {
                Double freq = fm.seek(true);                            // seek to next station, (up=true) → Double or null
                if (freq == null) break;
                int rssi = fm.signalStrength();                         // RSSI, () → int dBuV
                String stereo = fm.isStereo() ? "stereo" : "mono";      // stereo indicator, () → boolean

                char[] name = "        ".toCharArray();
                if (fm.hasRds()) {
                    for (int waited = 0; waited < 3000; waited += 40) {
                        int[] g = fm.readRdsGroup();                    // raw RDS blocks, (maxErrors=2) → int[4] or null
                        if (g != null && (g[1] >> 12) == 0) {           // group type 0A/0B: two characters per segment
                            int seg = g[1] & 0x03;
                            name[seg * 2] = (char) (g[3] >> 8);
                            name[seg * 2 + 1] = (char) (g[3] & 0xFF);
                        }
                        Thread.sleep(40);
                    }
                }
                System.out.printf("%6.2f MHz  RSSI=%3d dBuV  %s  %s%n", freq, rssi, stereo, new String(name));
                if (rssi > bestRssi) { bestRssi = rssi; bestFreq = freq; }
            }

            if (bestFreq > 0) {
                fm.setVolume(0);                                         // set volume, (level 0-15)
                fm.setFrequency(bestFreq);                               // tune, (frequencyMhz)
                for (int level = 0; level <= 10; level++) {              // fade in the strongest station
                    fm.setVolume(level);
                    Thread.sleep(200);
                }
                System.out.printf("Strongest: %.2f MHz%n", bestFreq);
            }
            fm.standby(true, false);                                     // power down, (enable, audioHighImpedance=false)
        }
    }
}
