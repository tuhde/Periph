///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.gas.Sgp40Minimal;

public class Minimal {

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x59").replaceFirst("^0[xX]", ""), 16);

        try (var connection = new I2CConnection(bus, addr)) {
            var sensor = new Sgp40Minimal(connection);                                              // Create SGP40 driver, (connection) → Sgp40Minimal
            sensor.init();                                                                          // Read serial number, () → void

            while (true) {
                var r = sensor.read();                                                              // Measure VOC signal, () → Measurement {vocRaw ticks, vocIndex}
                System.out.printf("raw %d  VOC index %d%n", r.vocRaw(), r.vocIndex());
                Thread.sleep(1000);
            }
        }
    }
}
