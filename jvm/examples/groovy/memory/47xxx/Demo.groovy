///usr/bin/env jbang "$0" "$@" ; exit $?
//GROOVY 4
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.2.1
//DEPS it.uhde:periph-groovy:1.2.1

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.memory.Eeram47xxxFull

def connection = new I2CConnection(1, 0x50, null, null, 2)                      // open SRAM connection, (bus, address 0x50, intPin, enPin, regBytes=2) → I2CConnection
def control = new I2CConnection(1, 0x18, null, null, 1)                         // open control connection, (bus, address 0x18, intPin, enPin, regBytes=1) → I2CConnection
try {
    def ram = new Eeram47xxxFull(connection, 2048, control)                     // construct driver, (connection, size, control) → Eeram47xxxFull

    // --- Power-fail-safe boot counter ---
    // A 4-byte big-endian counter at 0x000. With Auto-Store enabled and a
    // VCAP capacitor fitted it survives every power cut.
    def c = ram.read(0x0000, 4)                                                     // sequential read, (address, length) → byte array
    long counter = (((c[0] & 0xFFL) << 24) | ((c[1] & 0xFFL) << 16) | ((c[2] & 0xFFL) << 8) | (c[3] & 0xFFL)) + 1
    byte[] cb = [(byte) (counter >> 24), (byte) (counter >> 16), (byte) (counter >> 8), (byte) counter] as byte[]
    ram.write(0x0000, cb)                                                           // sequential write, (address, data)
    println("Boot count: ${counter}")

    // --- STATUS ---
    ram.setAutoStore(true)                                                          // enable/disable Auto-Store, (enable)
    println("AM=${ram.arrayModified()} ASE=${ram.autoStoreEnabled()} BP=${ram.blockProtect()} EVENT=${ram.event()}")

    // --- Logger: 100 records of 16 bytes, back-to-back with no delays ---
    // SRAM has no write cycle, so the records go in at full bus speed.
    int base = 0x0010, record = 16, count = 100
    long t0 = System.nanoTime()
    for (int i = 0; i < count; i++) {
        byte[] rec = new byte[record]
        rec[0] = (byte) (i >> 8); rec[1] = (byte) i
        System.arraycopy(cb, 0, rec, 4, 4)
        ram.write(base + i * record, rec)                                           // sequential write, (address, data)
    }
    double secs = (System.nanoTime() - t0) / 1e9d
    println("Logged ${count * record} bytes in ${String.format('%.3f', secs)} s = ${(long) (count * record / secs)} B/s")

    // --- Store, scramble, Recall ---
    ram.write(0x0000, cb)                                                           // sequential write, (address, data)
    ram.store()                                                                     // software Store SRAM → EEPROM, ()
    ram.write(0x0000, [(byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF] as byte[])
    ram.recall()                                                                    // software Recall EEPROM → SRAM, ()
    println("Counter survived recall: ${Arrays.equals(ram.read(0x0000, 4), cb)}")

    // --- Block protect: upper 1/64 (0x7E0-0x7FF on a 2048-byte part) ---
    def last = ram.size() - 1
    ram.writeByte(last, 0x55)
    ram.setBlockProtect(1)                                                          // set block-protect bits, (bp 0–7)
    try {
        ram.writeByte(last, 0xAA)
        println("Protected write was accepted (unexpected)")
    } catch (java.io.IOException e) {
        println("Protected write NACKed as expected")
    }
    println("Byte unchanged: ${ram.readByte(last) == 0x55}")
    ram.setBlockProtect(0)
    ram.clearEvent()                                                                // clear the EVENT flag, ()
    ram.fill(base, count * record, 0)                                               // fill a range, (address, length, value=0)
} finally {
    connection.close()
    control.close()
}
