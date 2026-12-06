///usr/bin/env jbang "$0" "$@" ; exit $?
//GROOVY 4
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.2.1
//DEPS it.uhde:periph-groovy:1.2.1

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.memory.Eeram47xxxMinimal

def connection = new I2CConnection(1, 0x50, null, null, 2)                      // open SRAM connection, (bus, address 0x50, intPin, enPin, regBytes=2) → I2CConnection
try {
    def ram = new Eeram47xxxMinimal(connection)                                 // construct driver, (connection, size=512) → Eeram47xxxMinimal

    5.times { i ->
        ram.writeByte(0x0000, i)                                                    // write a single byte, (address 0–size-1, value 0–255) → void
        def value = ram.readByte(0x0000)                                            // read a single byte, (address 0–size-1) → int
        println("Stored: ${value}")
        Thread.sleep(1000)
    }
} finally {
    connection.close()
}
