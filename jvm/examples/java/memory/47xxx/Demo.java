///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.2.1
//DEPS it.uhde:periph-java:1.2.1

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.memory.Eeram47xxxFull;

public class Demo {
    public static void main(String[] args) throws Exception {
        try (var connection = new I2CConnection(1, 0x50, null, null, 2);        // open SRAM connection, (bus, address 0x50, intPin, enPin, regBytes=2) → I2CConnection
             var control = new I2CConnection(1, 0x18, null, null, 1)) {         // open control connection, (bus, address 0x18, intPin, enPin, regBytes=1) → I2CConnection
            var ram = new Eeram47xxxFull(connection, 2048, control);            // construct driver, (connection, size, control) → Eeram47xxxFull

            // --- Power-fail-safe boot counter ---
            // A 4-byte big-endian counter at 0x000. With Auto-Store enabled and a
            // VCAP capacitor fitted it survives every power cut.
            byte[] c = ram.read(0x0000, 4);                                     // sequential read, (address, length) → byte[]
            long counter = (((long) (c[0] & 0xFF) << 24) | ((c[1] & 0xFF) << 16) | ((c[2] & 0xFF) << 8) | (c[3] & 0xFF)) + 1;
            byte[] cb = {(byte) (counter >> 24), (byte) (counter >> 16), (byte) (counter >> 8), (byte) counter};
            ram.write(0x0000, cb);                                              // sequential write, (address, data) → void
            System.out.println("Boot count: " + counter);

            // --- STATUS ---
            ram.setAutoStore(true);                                             // enable/disable Auto-Store, (enable) → void
            System.out.println("AM=" + ram.arrayModified() + " ASE=" + ram.autoStoreEnabled()
                + " BP=" + ram.blockProtect() + " EVENT=" + ram.event());

            // --- Logger: 100 records of 16 bytes, back-to-back with no delays ---
            // SRAM has no write cycle, so the records go in at full bus speed.
            final int base = 0x0010, record = 16, count = 100;
            long t0 = System.nanoTime();
            for (int i = 0; i < count; i++) {
                byte[] rec = new byte[record];
                rec[0] = (byte) (i >> 8); rec[1] = (byte) i;
                System.arraycopy(cb, 0, rec, 4, 4);
                ram.write(base + i * record, rec);                              // sequential write, (address, data) → void
            }
            double secs = (System.nanoTime() - t0) / 1e9;
            System.out.printf("Logged %d bytes in %.3f s = %d B/s%n", count * record, secs, (long) (count * record / secs));

            // --- Store, scramble, Recall ---
            ram.write(0x0000, cb);                                              // sequential write, (address, data) → void
            ram.store();                                                        // software Store SRAM → EEPROM, () → void
            ram.write(0x0000, new byte[]{(byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF});
            ram.recall();                                                       // software Recall EEPROM → SRAM, () → void
            System.out.println("Counter survived recall: " + java.util.Arrays.equals(ram.read(0x0000, 4), cb));

            // --- Block protect: upper 1/64 (0x7E0-0x7FF on a 2048-byte part) ---
            int last = ram.size() - 1;
            ram.writeByte(last, 0x55);
            ram.setBlockProtect(1);                                             // set block-protect bits, (bp 0–7) → void
            try {
                ram.writeByte(last, 0xAA);
                System.out.println("Protected write was accepted (unexpected)");
            } catch (java.io.IOException e) {
                System.out.println("Protected write NACKed as expected");
            }
            System.out.println("Byte unchanged: " + (ram.readByte(last) == 0x55));
            ram.setBlockProtect(0);
            ram.clearEvent();                                                   // clear the EVENT flag, () → void
            ram.fill(base, count * record, 0);                                  // fill a range, (address, length, value=0) → void
        }
    }
}
