///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.2.1
//DEPS it.uhde:periph-java:1.2.1

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.memory.Eeram47xxxFull;

public class Complete {
    public static void main(String[] args) throws Exception {
        try (var connection = new I2CConnection(1, 0x50, null, null, 2);        // open SRAM connection, (bus, address 0x50, intPin, enPin, regBytes=2) → I2CConnection
             var control = new I2CConnection(1, 0x18, null, null, 1)) {         // open control connection, (bus, address 0x18, intPin, enPin, regBytes=1) → I2CConnection
            var ram = new Eeram47xxxFull(connection, 512, control);             // construct driver, (connection, size, control) → Eeram47xxxFull

            System.out.println("Size: " + ram.size() + " bytes");               // array size, () → int
            ram.setMaxChunk(16);                                                // set max bytes per transaction, (maxChunk=30) → void
            System.out.println("maxChunk: " + ram.getMaxChunk());               // get max bytes per transaction, () → int

            ram.writeByte(0x0010, 0xA5);                                        // write a single byte, (address 0–size-1, value 0–255) → void
            System.out.printf("Byte: 0x%02X%n", ram.readByte(0x0010));          // read a single byte, (address 0–size-1) → int

            byte[] block = new byte[40];
            for (int i = 0; i < block.length; i++) block[i] = (byte) i;
            ram.write(0x0100, block);                                           // sequential write, (address, data) → void
            byte[] back = ram.read(0x0100, 40);                                 // sequential read, (address, length) → byte[]
            System.out.println("Block[39]: " + (back[39] & 0xFF));
            ram.fill(0x0100, 40, 0xFF);                                         // fill a range, (address, length, value=0) → void

            System.out.printf("STATUS: 0x%02X%n", ram.readStatus());            // read the STATUS register, () → int
            System.out.println("AM: " + ram.arrayModified());                   // array modified since last Store/Recall, () → boolean
            System.out.println("ASE: " + ram.autoStoreEnabled());               // Auto-Store enabled, () → boolean
            ram.setAutoStore(true);                                             // enable/disable Auto-Store, (enable) → void; waits TWC
            System.out.println("EVENT: " + ram.event());                        // Hardware Store seen on HS, () → boolean
            ram.clearEvent();                                                   // clear the EVENT flag, () → void
            System.out.println("BP: " + ram.blockProtect());                    // block-protect bits, () → int
            ram.setBlockProtect(0);                                             // set block-protect bits, (bp 0–7) → void

            ram.store();                                                        // software Store SRAM → EEPROM, () → void; waits TSTORE
            ram.recall();                                                       // software Recall EEPROM → SRAM, () → void; waits TRECALL
        }
    }
}
