///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.temperature.Mlx90632Minimal;

public class Minimal {

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x3A").replaceFirst("^0[xX]", ""), 16);

        try (var connection = new I2CConnection(bus, addr, null, null, 2)) {                          // open I²C bus, 16-bit register addresses, (bus, address=0x3A, null, null, regBytes=2) → I2CConnection
            var sensor = new Mlx90632Minimal(connection);                                           // Create MLX90632 driver, (connection) → Mlx90632Minimal
            sensor.init();                                                                          // Read calibration, set brown_out, () → void

            while (true) {
                double[] t = sensor.read();                                                         // Read temperatures, () → double[]{objectC, ambientC}
                System.out.printf("object %.2f °C  ambient %.2f °C%n", t[0], t[1]);
                Thread.sleep(1000);
            }
        }
    }
}
