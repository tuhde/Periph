///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-java:1.6.1

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.display.PCF2116Minimal;

public class Minimal {
    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.decode(System.getenv().getOrDefault("I2C_ADDR", "0x3A"));
        try (var connection = new I2CConnection(bus, addr)) {   // open I²C bus, (bus, address=0x3A) → I2CConnection
            var lcd = new PCF2116Minimal(connection);   // construct driver, (connection) → PCF2116Minimal — 2 x 24, display on, cursor off

            lcd.printAt(0, 0, "Hello, Periph!");   // write text, (col, row, text) → void
            lcd.printAt(0, 1, "PCF2116 2 x 24");   // write text, (col, row, text) → void
        }
    }
}
