///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.display.PCF8577CMinimal;

// Minimal example: Constructs the driver with the defaults (direct drive, bank A, all segments off) and
// lights S1…S32 one after the other.
public class Minimal {
    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.decode(System.getenv().getOrDefault("I2C_ADDR", "0x3A"));
        try (var connection = new I2CConnection(bus, addr)) {   // open I²C bus, (bus, address=0x3A) → I2CConnection
            var lcd = new PCF8577CMinimal(connection);   // construct driver, (connection) → PCF8577CMinimal

            for (int s = 1; s <= 32; s++) {
                lcd.setSegment(s, true);    // set segment, (segment 1–32, on=true) → void
                Thread.sleep(100);
                lcd.setSegment(s, false);   // set segment, (segment 1–32, on=true) → void
            }
            lcd.clear();                    // clear display, () → void
        }
    }
}
