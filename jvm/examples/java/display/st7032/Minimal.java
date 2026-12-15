///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-java:${periph.version:RELEASE}

// Blank or solid display? Check contrast (setContrast) and the booster capacitors first; the ST7032 has no V0 trimmer.
import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.connection.I2CCharLcdConnection;
import it.uhde.periph.chips.display.St7032Minimal;

public class Minimal {
    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.decode(System.getenv().getOrDefault("I2C_ADDR", "0x3E"));
        try (var connection = new I2CConnection(bus, addr)) {   // open I²C bus, (bus, address=0x3E) → I2CConnection
            var link = new I2CCharLcdConnection(connection);   // create I²C character LCD link, (connection) → I2CCharLcdConnection
            var lcd = new St7032Minimal(link);   // construct driver, (connection) → St7032Minimal

            lcd.printAt(0, 0, "Hello, Periph!");   // write text, (col, row, text) → void
            for (int seconds = 0; seconds < 10; seconds++) {
                lcd.printAt(0, 1, "Uptime " + seconds + " s");   // write text, (col, row, text) → void
                Thread.sleep(1000);
            }
        }
    }
}
