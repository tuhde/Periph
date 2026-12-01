///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-java:1.6.1

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.rtc.PCF8573Minimal;

public class Minimal {
    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, PCF8573Minimal.DEFAULT_ADDRESS)) {  // open I²C bus, (bus, address 0x68) → I2CConnection
            var rtc = new PCF8573Minimal(connection);                                      // construct driver, no bus access, (connection) → PCF8573Minimal

            for (int i = 0; i < 10; i++) {
                var t = rtc.getTime();                                                     // Read the clock, () → Time(month, day, hour, minute)
                System.out.printf("%02d-%02d %02d:%02d%n", t.month(), t.day(), t.hour(), t.minute());
                Thread.sleep(1000);
            }
        }
    }
}
