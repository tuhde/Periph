///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-java:1.6.1

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.gas.Sps30Minimal;

public class Minimal {

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x69").replaceFirst("^0[xX]", ""), 16);

        try (var connection = new I2CConnection(bus, addr)) {
            var sensor = new Sps30Minimal(connection);                                              // Create SPS30 driver, (connection) → Sps30Minimal
            sensor.init();                                                                          // Read article code, start measurement, () → void

            while (true) {
                var m = sensor.read();                                                              // Wait for next sample, () → Mass {pm1_0, pm2_5, pm4_0, pm10} µg/m³
                System.out.printf("PM1.0 %.1f  PM2.5 %.1f  PM4.0 %.1f  PM10 %.1f ug/m3%n", m.pm1_0(), m.pm2_5(), m.pm4_0(), m.pm10());
            }
        }
    }
}
