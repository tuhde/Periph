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
            val ram = Eeram47xxxFull(connection, 2048, control)                 // construct driver, (connection, size, control) → Eeram47xxxFull

            // --- Power-fail-safe boot counter ---
            // A 4-byte big-endian counter at 0x000. With Auto-Store enabled and a
            // VCAP capacitor fitted it survives every power cut.
            val c = ram.read(0x0000, 4)                                                     // sequential read, (address, length) → byte array
            val counter = (((c[0].toLong() and 0xFF) shl 24) or ((c[1].toLong() and 0xFF) shl 16) or ((c[2].toLong() and 0xFF) shl 8) or (c[3].toLong() and 0xFF)) + 1
            val cb = byteArrayOf((counter shr 24).toByte(), (counter shr 16).toByte(), (counter shr 8).toByte(), counter.toByte())
            ram.write(0x0000, cb)                                                           // sequential write, (address, data)
            println("Boot count: $counter")

            // --- STATUS ---
            ram.setAutoStore(true)                                                          // enable/disable Auto-Store, (enable)
            println("AM=${ram.arrayModified()} ASE=${ram.autoStoreEnabled()} BP=${ram.blockProtect()} EVENT=${ram.event()}")

            // --- Logger: 100 records of 16 bytes, back-to-back with no delays ---
            // SRAM has no write cycle, so the records go in at full bus speed.
            val base = 0x0010; val record = 16; val count = 100
            val t0 = System.nanoTime()
            for (i in 0 until count) {
                val rec = ByteArray(record)
                rec[0] = (i shr 8).toByte(); rec[1] = i.toByte()
                cb.copyInto(rec, 4)
                ram.write(base + i * record, rec)                                           // sequential write, (address, data)
            }
            val secs = (System.nanoTime() - t0) / 1e9
            println("Logged ${count * record} bytes in %.3f s = %d B/s".format(secs, (count * record / secs).toLong()))

            // --- Store, scramble, Recall ---
            ram.write(0x0000, cb)                                                           // sequential write, (address, data)
            ram.store()                                                                     // software Store SRAM → EEPROM, ()
            ram.write(0x0000, byteArrayOf(-1, -1, -1, -1))
            ram.recall()                                                                    // software Recall EEPROM → SRAM, ()
            println("Counter survived recall: ${ram.read(0x0000, 4).contentEquals(cb)}")

            // --- Block protect: upper 1/64 (0x7E0-0x7FF on a 2048-byte part) ---
            val last = ram.size() - 1
            ram.writeByte(last, 0x55)
            ram.setBlockProtect(1)                                                          // set block-protect bits, (bp 0–7)
            try {
                ram.writeByte(last, 0xAA)
                println("Protected write was accepted (unexpected)")
            } catch (e: java.io.IOException) {
                println("Protected write NACKed as expected")
            }
            println("Byte unchanged: ${ram.readByte(last) == 0x55}")
            ram.setBlockProtect(0)
            ram.clearEvent()                                                                // clear the EVENT flag, ()
            ram.fill(base, count * record, 0)                                               // fill a range, (address, length, value=0)
        }
    }
}
