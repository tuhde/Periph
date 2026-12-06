///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.temperature.TMP007Minimal;

public class Minimal {
    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, TMP007Minimal.DEFAULT_ADDRESS)) {   // open I²C bus, device address, (bus, address=0x40) → I2CConnection
            var sensor = new TMP007Minimal(connection);                                   // construct driver, checks DEVICE_ID == 0x0078, (connection) → TMP007Minimal

            for (int i = 0; i < 10; i++) {
                var obj = sensor.objectTemperature();                                     // Read object temperature, () → double °C
                var die = sensor.dieTemperature();                                        // Read die temperature, () → double °C
                System.out.printf("object %.3f °C, die %.3f °C%n", obj, die);
                Thread.sleep(1000);
            }
        }
    }
}
