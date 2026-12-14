///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-groovy:${periph.version:RELEASE}

// Blank display or solid blocks only? Turn the module's contrast trimmer (V0) first.
import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.connection.PCF8574CharLcdConnection
import it.uhde.periph.chips.display.Hd44780Minimal

int bus  = System.getenv("I2C_BUS")  ? System.getenv("I2C_BUS").toInteger()  : 1
String addrStr = System.getenv("I2C_ADDR") ?: "0x27"
int addr = Integer.decode(addrStr)

I2CConnection connection = new I2CConnection(bus, addr)   // open I²C bus, (bus, address=0x27) → I2CConnection
try {
    def link = new PCF8574CharLcdConnection(connection)   // create backpack link, (connection) → PCF8574CharLcdConnection
    def lcd = new Hd44780Minimal(link, 16, 2, "A00")   // construct driver, (connection, columns=16, rows=2, rom="A00") → Hd44780Minimal

    lcd.printAt(0, 0, "Hello, world!")   // write text, (col, row, text) → void
    for (int seconds = 0; seconds < 10; seconds++) {
        lcd.printAt(0, 1, "Uptime " + seconds + " s")   // write text, (col, row, text) → void
        Thread.sleep(1000)
    }
} finally {
    connection.close()
}
