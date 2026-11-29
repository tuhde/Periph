///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-java:1.6.1
import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.rtc.Ds1371Minimal;

public class Minimal {
    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, Ds1371Minimal.DEFAULT_ADDRESS)) {      // open I²C bus, fixed device address, (bus, address) → I2CConnection
            var rtc = new Ds1371Minimal(connection);                                        // Create DS1371 driver, (connection) → Ds1371Minimal

            for (int i = 0; i < 10; i++) {
                long seconds = rtc.getSeconds();                                             // Read 32-bit counter, () → long s since 1970-01-01 UTC
                var dt = rtc.getDatetime();                                                  // Read UTC date/time, () → DateTime
                System.out.printf("%d  %04d-%02d-%02dT%02d:%02d:%02dZ%n", seconds,
                        dt.year(), dt.month(), dt.day(), dt.hour(), dt.minute(), dt.second());
                Thread.sleep(1000);
            }
        }
    }
}
