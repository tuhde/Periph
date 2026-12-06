///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.light.Veml7700Minimal;

/**
 * Minimal example: read the illuminance once a second
 * (gain ×1, 100 ms integration time, power saving off).
 */
public class Minimal {
    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, Veml7700Minimal.DEFAULT_ADDRESS)) {           // open I²C bus, device address, (bus, address=0x10) → I2CConnection
            var sensor = new Veml7700Minimal(connection);                                          // construct driver, (connection) → Veml7700Minimal
            for (int i = 0; i < 20; i++) {
                System.out.printf("%.2f lx%n", sensor.readLux());                                  // Read illuminance, () → double lx
                Thread.sleep(1000);
            }
        }
    }
}
