///usr/bin/env jbang "$0" "$@" ; exit $?
//KOTLIN 2.0+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.2.1
//DEPS it.uhde:periph-kotlin:1.2.1

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.memory.Eeram47xxxFull

fun main() {
    I2CConnection(1, 0x50, null, null, 2).use { connection ->                   // open SRAM connection, (bus, address 0x50, intPin, enPin, regBytes=2) → I2CConnection
        I2CConnection(1, 0x18, null, null, 1).use { control ->                  // open control connection, (bus, address 0x18, intPin, enPin, regBytes=1) → I2CConnection
            val ram = Eeram47xxxFull(connection, 512, control)                  // construct driver, (connection, size, control) → Eeram47xxxFull

            println("Size: ${ram.size()} bytes")                                            // array size, () → Int
            ram.maxChunk = 16                                                               // set max bytes per transaction, (maxChunk=30) → Unit
            println("maxChunk: ${ram.maxChunk}")                                            // get max bytes per transaction

            ram.writeByte(0x0010, 0xA5)                                                     // write a single byte, (address 0–size-1, value 0–255)
            println("Byte: 0x%02X".format(ram.readByte(0x0010)))                            // read a single byte, (address 0–size-1)

            val block = ByteArray(40) { it.toByte() }
            ram.write(0x0100, block)                                                        // sequential write, (address, data)
            val back = ram.read(0x0100, 40)                                                 // sequential read, (address, length) → byte array
            println("Block[39]: ${back[39].toInt() and 0xFF}")
            ram.fill(0x0100, 40, 0xFF)                                                      // fill a range, (address, length, value=0)

            println("STATUS: 0x%02X".format(ram.readStatus()))                              // read the STATUS register, () → int
            println("AM: ${ram.arrayModified()}")                                           // array modified since last Store/Recall, () → boolean
            println("ASE: ${ram.autoStoreEnabled()}")                                       // Auto-Store enabled, () → boolean
            ram.setAutoStore(true)                                                          // enable/disable Auto-Store, (enable); waits TWC
            println("EVENT: ${ram.event()}")                                                // Hardware Store seen on HS, () → boolean
            ram.clearEvent()                                                                // clear the EVENT flag, ()
            println("BP: ${ram.blockProtect()}")                                            // block-protect bits, () → int
            ram.setBlockProtect(0)                                                          // set block-protect bits, (bp 0–7)

            ram.store()                                                                     // software Store SRAM → EEPROM, (); waits TSTORE
            ram.recall()                                                                    // software Recall EEPROM → SRAM, (); waits TRECALL
        }
    }
}
