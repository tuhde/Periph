///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-java:1.6.1

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.gyroscope.ITG3200Minimal;

public class Minimal {
    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, ITG3200Minimal.DEFAULT_ADDRESS)) { // open I²C bus, device address, (bus, address=0x68) → I2CConnection
            var s = new ITG3200Minimal(connection); // construct driver, writes the defaults, (connection) → ITG3200Minimal

            for (int i = 0; i < 50; i++) {                                                                       // Read angular rates, () → double[] {x, y, z} °/s
                double[] r = s.readGyro();
                System.out.printf("x=%.2f y=%.2f z=%.2f °/s%n", r[0], r[1], r[2]);
                Thread.sleep(100);
            }
        }
    }
}
