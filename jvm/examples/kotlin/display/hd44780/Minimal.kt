///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-kotlin:${periph.version:RELEASE}

// Blank display or solid blocks only? Turn the module's contrast trimmer (V0) first.
import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.connection.PCF8574CharLcdConnection
import it.uhde.periph.chips.display.Hd44780Minimal

fun main() {
    val bus  = System.getenv("I2C_BUS")?.toInt()  ?: 1
    val addr = System.getenv("I2C_ADDR")?.let { Integer.decode(it) } ?: 0x27
    I2CConnection(bus, addr).use { connection ->   // open I²C bus, (bus, address=0x27) → I2CConnection
        val link = PCF8574CharLcdConnection(connection)   // create backpack link, (connection) → PCF8574CharLcdConnection
        val lcd = Hd44780Minimal(link, 16, 2, "A00")   // construct driver, (connection, columns=16, rows=2, rom="A00") → Hd44780Minimal

        lcd.printAt(0, 0, "Hello, world!")   // write text, (col, row, text) → void
        for (seconds in 0 until 10) {
            lcd.printAt(0, 1, "Uptime " + seconds + " s")   // write text, (col, row, text) → void
            Thread.sleep(1000)
        }
    }
}
