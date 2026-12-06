///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.light.Veml6070Minimal;

public class Minimal {

    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, 0x38); var connectionMsb = new I2CConnection(bus, 0x39)) {
            var sensor = new Veml6070Minimal(connection, connectionMsb);                                // Create VEML6070 driver, (connection, connectionMsb) → Veml6070Minimal
            sensor.init();                                                                              // Start at 1T, ACK off, () → void

            while (true) {
                Thread.sleep(200);                                                                      // at least one refresh time (125 ms at RSET 300 kΩ)
                var steps = sensor.readUva();                                                           // Read UVA, () → int steps
                System.out.printf("UVA %d steps%n", steps);
            }
        }
    }
}
