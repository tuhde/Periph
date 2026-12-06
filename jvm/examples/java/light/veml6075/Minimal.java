///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.light.Veml6075Minimal;

/**
 * Minimal example: read UVA, UVB and the UV index once a second
 * (100 ms integration, normal dynamic, continuous mode).
 */
public class Minimal {
    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, Veml6075Minimal.DEFAULT_ADDRESS)) {           // open I²C bus, device address, (bus, address=0x10) → I2CConnection
            var sensor = new Veml6075Minimal(connection);                              // construct driver, (connection) → Veml6075Minimal
            for (int i = 0; i < 20; i++) {
                var r = sensor.read();                                                             // Read UV, () → Reading(uva, uvb, uvIndex)
                System.out.printf("UVA %d  UVB %d  UV index %.2f%n", r.uva(), r.uvb(), r.uvIndex());
                Thread.sleep(1000);
            }
        }
    }
}
