///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-kotlin:1.6.1

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.display.PCF8566Minimal

// Minimal example: a four-digit counter on a 7-segment LCD (1:4 mux, 1/3 bias, display on).
fun main() {
    val bus  = System.getenv("I2C_BUS")?.toInt()  ?: 1
    val addr = System.getenv("I2C_ADDR")?.let { Integer.decode(it) } ?: 0x3E
    I2CConnection(bus, addr).use { connection ->   // open I²C bus, (bus, address=0x3E) → I2CConnection
        val lcd = PCF8566Minimal(connection)   // construct driver, (connection) → PCF8566Minimal

        for (n in 0 until 20) {
            var v = n
            for (pos in 3 downTo 0) {
                lcd.setDigit7seg(pos, PCF8566Minimal.SEVEN_SEG[v % 10])   // write one digit, (position 0–11, segments) → void
                v /= 10
            }
            println(n)
            Thread.sleep(1000)
        }
    }
}
