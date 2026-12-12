///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.magnetometer.MAG3110Minimal;

public class Minimal {

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x0E").replaceFirst("^0[xX]", ""), 16);

        try (var connection = new I2CConnection(bus, addr)) {
            var sensor = new MAG3110Minimal(connection);                                             // Create MAG3110 driver, (connection) → MAG3110Minimal
            sensor.init();                                                                          // Check WHO_AM_I, start 80 Hz / OSR 16, () → void

            while (true) {
                var f = sensor.readField();                                                         // Read magnetic field, () → double[] {x, y, z} µT
                System.out.printf("X=%.1f uT  Y=%.1f uT  Z=%.1f uT%n", f[0], f[1], f[2]);
                Thread.sleep(200);
            }
        }
    }
}
