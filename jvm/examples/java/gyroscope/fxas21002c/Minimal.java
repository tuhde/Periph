///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.0-SNAPSHOT
//DEPS it.uhde:periph-java:1.0-SNAPSHOT

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.gyroscope.FXAS21002CMinimal;

public class Minimal {
    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));
        try (var conn = new I2CConnection(bus, 0x20)) {
            var gyro = new FXAS21002CMinimal(conn);                    // Create FXAS21002C driver, (connection)
            for (int i = 0; i < 10; i++) {
                double[] w = gyro.gyro();                              // Read angular rate, () → [x, y, z] rad/s
                System.out.printf("x=%.3f y=%.3f z=%.3f rad/s%n", w[0], w[1], w[2]);
                Thread.sleep(100);
            }
        }
    }
}
