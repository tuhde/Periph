///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-groovy:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.display.PCF2116Minimal

int bus  = System.getenv("I2C_BUS")  ? System.getenv("I2C_BUS").toInteger()  : 1
String addrStr = System.getenv("I2C_ADDR") ?: "0x3A"
int addr = Integer.decode(addrStr)

I2CConnection connection = new I2CConnection(bus, addr)   // open I²C bus, (bus, address=0x3A) → I2CConnection
try {
    def lcd = new PCF2116Minimal(connection)   // construct driver, (connection) → PCF2116Minimal — 2 x 24, display on, cursor off

    lcd.printAt(0, 0, "Hello, Periph!")   // write text, (col, row, text) → void
    lcd.printAt(0, 1, "PCF2116 2 x 24")   // write text, (col, row, text) → void
} finally {
    connection.close()
}
