///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-kotlin:${periph.version:RELEASE}

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.display.PCF2119Minimal

fun main() {
    val bus  = System.getenv("I2C_BUS")?.toInt()  ?: 1
    val addr = System.getenv("I2C_ADDR")?.let { Integer.decode(it) } ?: 0x3A
    I2CConnection(bus, addr).use { connection ->   // open I²C bus, (bus, address=0x3A) → I2CConnection
        // vlcd = 5.0 V switches the internal LCD voltage generator on; use 0 with an external VLCD supply
        // (a module without external supply shows nothing while vlcd is 0).
        val lcd = PCF2119Minimal(connection, 2119, "A", 5.0)   // construct driver, (connection, variant, charset, vlcd) → PCF2119Minimal — 2 x 16, display on, cursor off

        lcd.printAt(0, 0, "Hello, Periph!")   // write text, (col, row, text) → void
        lcd.printAt(0, 1, "PCF2119 2 x 16")   // write text, (col, row, text) → void
    }
}
