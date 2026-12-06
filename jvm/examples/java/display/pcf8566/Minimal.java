///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.display.PCF8566Minimal;

// Minimal example: a four-digit counter on a 7-segment LCD (1:4 mux, 1/3 bias, display on).
public class Minimal {
    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.decode(System.getenv().getOrDefault("I2C_ADDR", "0x3E"));
        try (var connection = new I2CConnection(bus, addr)) {   // open I²C bus, (bus, address=0x3E) → I2CConnection
            var lcd = new PCF8566Minimal(connection);   // construct driver, (connection) → PCF8566Minimal

            for (int n = 0; n < 20; n++) {
                int v = n;
                for (int pos = 3; pos >= 0; pos--) {
                    lcd.setDigit7seg(pos, PCF8566Minimal.SEVEN_SEG[v % 10]);   // write one digit, (position 0–11, segments) → void
                    v /= 10;
                }
                System.out.println(n);
                Thread.sleep(1000);
            }
        }
    }
}
