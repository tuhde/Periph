///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.comms.TEA5767Minimal;

public class Minimal {
    public static void main(String[] args) throws Exception {
        try (var connection = new I2CConnection(1, 0x60)) {              // open I²C bus 1, device 0x60, (bus, address) → I2CConnection
            var fm = new TEA5767Minimal(connection, 100.0);              // construct driver, (connection, frequencyMhz=100.0 MHz) → TEA5767Minimal

            while (true) {
                Double freq = fm.seek(true);                            // seek next station, (up=true) → Double MHz or null
                if (freq == null) {
                    fm.setFrequency(87.5);                              // tune to frequency, (frequencyMhz MHz)
                } else {
                    System.out.printf("%.2f MHz%n", freq);
                }
                Thread.sleep(3000);
            }
        }
    }
}
