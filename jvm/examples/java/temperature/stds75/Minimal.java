///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-java:1.6.1

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.temperature.STDS75Minimal;

public class Minimal {
    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, STDS75Minimal.DEFAULT_ADDRESS)) {                 // open I²C bus, device address, (bus, address=0x48) → I2CConnection
            var sensor = new STDS75Minimal(connection);                                                // construct driver (no bus access), (connection) → STDS75Minimal

            for (int i = 0; i < 10; i++) {
                var t = sensor.readTemperature();                                                     // Read temperature, () → double °C
                System.out.printf("%.3f °C%n", t);
                Thread.sleep(1000);
            }
        }
    }
}
