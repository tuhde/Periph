///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-groovy:${periph.version:RELEASE}

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.display.PCF2119Minimal

int bus  = System.getenv("I2C_BUS")  ? System.getenv("I2C_BUS").toInteger()  : 1
String addrStr = System.getenv("I2C_ADDR") ?: "0x3A"
int addr = Integer.decode(addrStr)

I2CConnection connection = new I2CConnection(bus, addr)   // open I²C bus, (bus, address=0x3A) → I2CConnection
try {
    // vlcd = 5.0 V switches the internal LCD voltage generator on; use 0 with an external VLCD supply
    // (a module without external supply shows nothing while vlcd is 0).
    def lcd = new PCF2119Minimal(connection, 2119, "A", 5.0)   // construct driver, (connection, variant, charset, vlcd) → PCF2119Minimal — 2 x 16, display on, cursor off

    lcd.printAt(0, 0, "Hello, Periph!")   // write text, (col, row, text) → void
    lcd.printAt(0, 1, "PCF2119 2 x 16")   // write text, (col, row, text) → void
} finally {
    connection.close()
}
