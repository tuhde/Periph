///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-kotlin:1.7.0

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.display.PCF2116Minimal

fun main() {
    val bus  = System.getenv("I2C_BUS")?.toInt()  ?: 1
    val addr = System.getenv("I2C_ADDR")?.let { Integer.decode(it) } ?: 0x3A
    I2CConnection(bus, addr).use { connection ->   // open I²C bus, (bus, address=0x3A) → I2CConnection
        val lcd = PCF2116Minimal(connection)   // construct driver, (connection) → PCF2116Minimal — 2 x 24, display on, cursor off

        lcd.printAt(0, 0, "Hello, Periph!")   // write text, (col, row, text) → void
        lcd.printAt(0, 1, "PCF2116 2 x 24")   // write text, (col, row, text) → void
    }
}
