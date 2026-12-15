///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-kotlin:${periph.version:RELEASE}

// Blank or solid display? Check contrast (setContrast) and the booster capacitors first; the ST7032 has no V0 trimmer.
import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.connection.I2CCharLcdConnection
import it.uhde.periph.chips.display.St7032Minimal

fun main() {
    val bus  = System.getenv("I2C_BUS")?.toInt()  ?: 1
    val addr = System.getenv("I2C_ADDR")?.let { Integer.decode(it) } ?: 0x3E
    I2CConnection(bus, addr).use { connection ->   // open I²C bus, (bus, address=0x3E) → I2CConnection
        val link = I2CCharLcdConnection(connection)   // create I²C character LCD link, (connection) → I2CCharLcdConnection
        val lcd = St7032Minimal(link)   // construct driver, (connection) → St7032Minimal

        lcd.printAt(0, 0, "Hello, Periph!")   // write text, (col, row, text) → void
        for (seconds in 0 until 10) {
            lcd.printAt(0, 1, "Uptime " + seconds + " s")   // write text, (col, row, text) → void
            Thread.sleep(1000)
        }
    }
}
