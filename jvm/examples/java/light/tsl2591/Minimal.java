///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.light.Tsl2591Minimal;

public class Minimal {
    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, Tsl2591Minimal.DEFAULT_ADDRESS)) {            // open I²C bus, device address, (bus, address=0x29) → I2CConnection
            var sensor = new Tsl2591Minimal(connection);                                           // construct driver, (connection) → Tsl2591Minimal
            for (int i = 0; i < 10; i++) {
                System.out.printf("%.2f lx%n", sensor.read());                                     // Read illuminance, () → double lux
                Thread.sleep(1000);
            }
        }
    }
}
