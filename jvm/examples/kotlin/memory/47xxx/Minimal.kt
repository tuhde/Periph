///usr/bin/env jbang "$0" "$@" ; exit $?
//KOTLIN 2.0+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.2.1
//DEPS it.uhde:periph-kotlin:1.2.1

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.memory.Eeram47xxxMinimal

fun main() {
    I2CConnection(1, 0x50, null, null, 2).use { connection ->                   // open SRAM connection, (bus, address 0x50, intPin, enPin, regBytes=2) → I2CConnection
        val ram = Eeram47xxxMinimal(connection)                                 // construct driver, (connection, size=512) → Eeram47xxxMinimal

        repeat(5) { i ->
            ram.writeByte(0x0000, i)                                                    // write a single byte, (address 0–size-1, value 0–255) → Unit
            val value = ram.readByte(0x0000)                                            // read a single byte, (address 0–size-1) → Int
            println("Stored: $value")
            Thread.sleep(1000)
        }
    }
}
