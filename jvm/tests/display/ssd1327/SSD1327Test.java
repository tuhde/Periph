///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.display.SSD1327Full;

public class SSD1327Test {

    static int passed = 0;
    static int failed = 0;

    static void checkTrue(String label, boolean condition) {
        if (condition) { System.out.println("PASS " + label); passed++; }
        else           { System.out.println("FAIL " + label); failed++; }
    }

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.decode(System.getenv().getOrDefault("I2C_ADDR", "0x3C"));

        try (var conn = new I2CConnection(bus, addr)) {
            var chip = new SSD1327Full(conn);
            // The SSD1327 is write-only: the picture is verified by eye (see the demo example).
            checkTrue("geometry_128x128", chip.width() == 128 && chip.height() == 128);

            chip.clear(0);
            for (int g = 0; g < 16; g++) chip.drawRect(g * 8, 0, 8, 128, g, true);
            chip.drawRect(0, 0, 128, 128, 15, false);
            chip.drawLine(0, 0, 127, 127, 8);
            chip.show();
            checkTrue("framebuffer_pixels", chip.getPixel(8, 5) == 1 && chip.getPixel(127, 5) == 15);
            chip.drawRect(100, 100, 20, 20, 15, true);
            chip.showRegion(100, 100, 20, 20);

            chip.setContrast(0x40);
            chip.setContrast(0x7F);
            chip.setInvert(true);
            chip.setInvert(false);
            chip.setAllOn(1);
            chip.setAllOn(2);
            chip.setAllOn(0);
            chip.setFlip(true, true);
            chip.setFlip(false, false);
            chip.setStartLine(16);
            chip.setStartLine(0);
            chip.setDisplayOffset(0);
            chip.setMultiplex(128);
            chip.setClock(1, 0);
            chip.setPhaseLength(4, 7);
            chip.setSecondPrecharge(false, 4);
            chip.setPrechargeVoltage(5);
            chip.setVcomh(5);
            chip.setGrayTable(new int[] {1, 2, 3, 4, 6, 8, 10, 12, 14, 16, 18, 20, 22, 24, 28});
            chip.setGrayTable(null);
            chip.setCommandLock(false);
            chip.setScrollHorizontal(true, 0, 127, 0, 0, 63);
            chip.scrollStart();
            chip.scrollStop();
            chip.sleep(true);
            chip.wake();
            chip.show();
            checkTrue("commands_accepted", true);
        } catch (Exception e) {
            System.out.println("FAIL exception: " + e);
            failed++;
        }
        System.out.println("===DONE: " + passed + " passed, " + failed + " failed===");
        System.exit(failed == 0 ? 0 : 1);
    }
}
