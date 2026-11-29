///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.0
//DEPS it.uhde:periph-java:1.6.0

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.light.Vcnl4040Minimal;

public class Minimal {
    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, Vcnl4040Minimal.DEFAULT_ADDRESS)) {           // open I²C bus, device address, (bus, address=0x60) → I2CConnection
            var sensor = new Vcnl4040Minimal(connection);                                          // construct driver, (connection) → Vcnl4040Minimal
            for (int i = 0; i < 50; i++) {
                int proximity = sensor.readProximity();                                            // Read proximity, () → int counts
                double lux = sensor.readLux();                                                     // Read ambient light, () → double lux
                System.out.printf("proximity %d  %.1f lx%n", proximity, lux);
                Thread.sleep(200);
            }
        }
    }
}
