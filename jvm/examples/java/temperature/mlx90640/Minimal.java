///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.temperature.Mlx90640Minimal;

public class Minimal {

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x33").replaceFirst("^0[xX]", ""), 16);

        try (var connection = new I2CConnection(bus, addr, null, null, 2)) {                          // open I²C bus, 16-bit register addresses, (bus, address=0x33, null, null, regBytes=2) → I2CConnection
            var sensor = new Mlx90640Minimal(connection);                                           // Create MLX90640 driver, (connection) → Mlx90640Minimal
            sensor.init();                                                                          // Read the EEPROM calibration, () → void

            while (true) {
                double[] frame = sensor.readFrame();                                                // Read frame, () → double[768] °C, row-major 24 × 32
                double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
                for (double t : frame) if (!Double.isNaN(t)) { lo = Math.min(lo, t); hi = Math.max(hi, t); }
                double ambient = sensor.readAmbient();                                              // Read ambient, () → double °C
                System.out.printf("min %.1f °C  max %.1f °C  centre %.1f °C  ambient %.1f °C%n", lo, hi, frame[12 * 32 + 16], ambient);
            }
        }
    }
}
