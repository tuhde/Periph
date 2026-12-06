///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.2.1
//DEPS it.uhde:periph-java:1.2.1

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.memory.Eeram47xxxFull;

public class Eeram47xxxTest {

    static int passed = 0;
    static int failed = 0;

    static void checkTrue(String label, boolean condition) {
        if (condition) { System.out.println("PASS " + label); passed++; }
        else           { System.out.println("FAIL " + label); failed++; }
    }

    static void checkEqBytes(String label, byte[] got, byte[] expected) {
        if (got.length != expected.length) {
            System.out.println("FAIL " + label + ": got len " + got.length + ", expected " + expected.length);
            failed++;
            return;
        }
        for (int i = 0; i < got.length; i++) {
            if (got[i] != expected[i]) {
                System.out.println("FAIL " + label + ": byte " + i + " got 0x" + String.format("%02X", got[i] & 0xFF) +
                                   ", expected 0x" + String.format("%02X", expected[i] & 0xFF));
                failed++;
                return;
            }
        }
        System.out.println("PASS " + label);
        passed++;
    }

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x50").replaceFirst("^0[xX]", ""), 16);

        try (var connection = new I2CConnection(bus, addr, null, null, 2);
             var control = new I2CConnection(bus, addr - 0x38, null, null, 1)) {
            var ram = new Eeram47xxxFull(connection, 512, control);

            checkTrue("size 512", ram.size() == 512);

            ram.writeByte(0x0010, 0x5A);
            checkTrue("writeByte/readByte round-trip", ram.readByte(0x0010) == 0x5A);

            byte[] data = new byte[100];
            for (int i = 0; i < data.length; i++) data[i] = (byte) i;
            ram.write(0x0100, data);
            checkEqBytes("chunked write/read round-trip", ram.read(0x0100, data.length), data);

            byte[] c3 = new byte[100];
            java.util.Arrays.fill(c3, (byte) 0xC3);
            ram.fill(0x0100, 100, 0xC3);
            checkEqBytes("fill", ram.read(0x0100, 100), c3);

            ram.write(0x01FE, new byte[]{0x12, 0x34});
            checkEqBytes("last bytes round-trip", ram.read(0x01FE, 2), new byte[]{0x12, 0x34});

            try {
                ram.read(0x01FF, 2);
                checkTrue("wrap rejected", false);
            } catch (IllegalArgumentException e) {
                checkTrue("wrap rejected", true);
            }

            ram.setAutoStore(true);
            checkTrue("autoStoreEnabled", ram.autoStoreEnabled());
            ram.writeByte(0x0020, 0x01);
            checkTrue("arrayModified after write", ram.arrayModified());
            ram.setBlockProtect(0);
            checkTrue("blockProtect 0", ram.blockProtect() == 0);
            ram.clearEvent();
            checkTrue("event cleared", !ram.event());

            // Store, scramble, Recall: the stored value must return.
            byte[] magic = {(byte) 0xDE, (byte) 0xAD, (byte) 0xBE, (byte) 0xEF};
            ram.write(0x0000, magic);
            ram.store();
            checkTrue("arrayModified cleared by store", !ram.arrayModified());
            ram.write(0x0000, new byte[]{(byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF});
            ram.recall();
            checkEqBytes("recall restores stored data", ram.read(0x0000, 4), magic);

            // Block protect: upper 1/64 (0x1F8-0x1FF) NACKs writes.
            ram.writeByte(0x01FF, 0x11);
            ram.setBlockProtect(1);
            checkTrue("blockProtect 1", ram.blockProtect() == 1);
            boolean nacked = false;
            try {
                ram.writeByte(0x01FF, 0x22);
            } catch (java.io.IOException e) {
                nacked = true;
            }
            checkTrue("protected write NACKed", nacked);
            checkTrue("protected byte unchanged", ram.readByte(0x01FF) == 0x11);
            ram.setBlockProtect(0);
        }

        System.out.printf("===DONE: %d passed, %d failed===%n", passed, failed);
        System.exit(failed == 0 ? 0 : 1);
    }
}
