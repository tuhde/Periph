///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-java:${periph.version:RELEASE}

import it.uhde.periph.connection.DisplayConnection;
import it.uhde.periph.connection.SysfsOutputPin;
import it.uhde.periph.connection.WireMode;
import it.uhde.periph.chips.display.St7796sFull;
import it.uhde.periph.chips.display.St7796sMinimal;

// Hardware smoke test: the picture itself is verified by eye (see the demo example).
// Wiring as in the examples: SPI0 CE0, DC=GPIO25, RES=GPIO17, BL=GPIO24 (no BUSY line).
public class St7796sTest {

    static int passed = 0;
    static int failed = 0;

    static void checkTrue(String label, boolean condition) {
        if (condition) { System.out.println("PASS " + label); passed++; }
        else           { System.out.println("FAIL " + label); failed++; }
    }

    public static void main(String[] args) throws Exception {
        int dcGpio   = Integer.parseInt(System.getenv().getOrDefault("DISPLAY_DC", "25"));
        int resGpio  = Integer.parseInt(System.getenv().getOrDefault("DISPLAY_RES", "17"));
        int blGpio   = Integer.parseInt(System.getenv().getOrDefault("DISPLAY_BL", "24"));

        try (var connection = DisplayConnection.hardware(0, 0, 15_000_000, new SysfsOutputPin(dcGpio),
                new SysfsOutputPin(resGpio), null, WireMode.SIMPLEX).withBacklight(new SysfsOutputPin(blGpio))) {
            var tft = new St7796sFull(connection);
            checkTrue("init_valid", true);
            checkTrue("geometry_320x480", tft.width() == 320 && tft.height() == 480);
            tft.setRotation(1);
            checkTrue("rotation_swaps_size", tft.width() == 480 && tft.height() == 320);
            tft.setRotation(0);
            checkTrue("color565", St7796sFull.color565(255, 0, 0) == St7796sFull.RED);
            boolean rejected = false;
            try {
                tft.beginPixels(0, 0, 321, 1);
            } catch (IllegalArgumentException e) {
                rejected = true;
            }
            checkTrue("window_outside_rejected", rejected);

            boolean ok;
            try {
                tft.fill(St7796sFull.BLUE);
                tft.fillRect(10, 10, 40, 30, St7796sFull.RED);
                tft.drawLine(0, 0, 319, 479, St7796sFull.WHITE);
                tft.drawRect(20, 60, 50, 40, St7796sFull.GREEN, false);
                tft.blit(5, 5, 4, 4, new byte[32]);
                tft.beginPixels(100, 100, 8, 8);
                tft.writePixels(new byte[128]);
                tft.endPixels();
                tft.setScrollArea(0, 0);
                tft.scroll(10);
                tft.scrollOff();
                tft.setPartialArea(0, 99);
                tft.partialOff();
                tft.setIdle(true);
                tft.setIdle(false);
                tft.setDotInversion(1);
                tft.setBrightness(255);
                tft.setFrameRate();
                tft.sleep();
                tft.wake();
                tft.displayOff();
                tft.displayOn();
                ok = true;
            } catch (java.io.IOException e) { ok = false; }
            checkTrue("commands_accepted", ok);
        } catch (java.io.IOException e) {
            checkTrue("init_valid", false);
        }
        System.out.println("===DONE: " + passed + " passed, " + failed + " failed===");
        System.exit(failed == 0 ? 0 : 1);
    }
}
