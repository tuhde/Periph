///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.temperature.MLX90614Minimal;

public class Minimal {
    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, MLX90614Minimal.DEFAULT_ADDRESS)) {              // open I²C bus, device address, (bus, address=0x5A) → I2CConnection
            var sensor = new MLX90614Minimal(connection);                                             // construct driver (no bus access), (connection, address=0x5A) → MLX90614Minimal

            for (int i = 0; i < 10; i++) {
                var t = sensor.readObjectTemperature();                                               // Read object temperature, () → double °C
                System.out.printf("%.2f °C%n", t);
                Thread.sleep(1000);
            }
        }
    }
}
