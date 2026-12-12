///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.gas.Scd40Minimal;

public class Minimal {

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x62").replaceFirst("^0[xX]", ""), 16);

        try (var connection = new I2CConnection(bus, addr)) {
            var sensor = new Scd40Minimal(connection);                                              // Create SCD40 driver, (connection) → Scd40Minimal
            sensor.init();                                                                          // Stop, read serial, start periodic, () → void

            while (true) {
                var r = sensor.read();                                                              // Wait for the next sample, () → Measurement {co2Ppm ppm, temperatureC °C, humidityRh %RH}
                System.out.printf("CO2 %.0f ppm  %.2f C  %.1f %%RH%n", r.co2Ppm(), r.temperatureC(), r.humidityRh());
            }
        }
    }
}
