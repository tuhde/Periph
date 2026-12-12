///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0
import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.rtc.MCP7940NMinimal;

public class Minimal {
    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, MCP7940NMinimal.DEFAULT_ADDRESS)) {      // open I²C bus, fixed device address, (bus, address) → I2CConnection
            var rtc = new MCP7940NMinimal(connection);                                        // Create MCP7940N driver, (connection) → MCP7940NMinimal
            rtc.setDatetime(2027, 1, 1, 5, 12, 0, 0);                                         // Write date/time and start the oscillator, (year, month, day, weekday, hour, minute, second) → void

            for (int i = 0; i < 10; i++) {
                var dt = rtc.getDatetime();                                                  // Read date/time, () → DateTime
                System.out.printf("%04d-%02d-%02d %02d:%02d:%02d weekday %d%n",
                        dt.year(), dt.month(), dt.day(), dt.hour(), dt.minute(), dt.second(), dt.weekday());
                Thread.sleep(1000);
            }
        }
    }
}
