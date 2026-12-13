///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.DisplayConnection;
import it.uhde.periph.connection.SysfsOutputPin;
import it.uhde.periph.connection.WireMode;
import it.uhde.periph.chips.display.St7789Full;
import it.uhde.periph.chips.display.St7789Minimal;

// Hardware smoke test: the picture itself is verified by eye (see the demo example).
// Wiring as in the examples: SPI0 CE0, DC=GPIO25, RES=GPIO17, BL=GPIO24 (no BUSY line).
public class St7789Test {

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

        try (var connection = DisplayConnection.hardware(0, 0, 32_000_000, new SysfsOutputPin(dcGpio),
                new SysfsOutputPin(resGpio), null, WireMode.SIMPLEX).withBacklight(new SysfsOutputPin(blGpio))) {
            var tft = new St7789Full(connection);
            checkTrue("init_valid", true);
            checkTrue("geometry_240x320", tft.width() == 240 && tft.height() == 320);
            tft.setRotation(1);
            checkTrue("rotation_swaps_size", tft.width() == 320 && tft.height() == 240);
            tft.setRotation(0);
            checkTrue("color565", St7789Full.color565(255, 0, 0) == St7789Full.RED);
            boolean rejected = false;
            try {
                tft.beginPixels(0, 0, 241, 1);
            } catch (IllegalArgumentException e) {
                rejected = true;
            }
            checkTrue("window_outside_rejected", rejected);

            boolean ok;
            try {
                tft.fill(St7789Full.BLUE);
                tft.fillRect(10, 10, 40, 30, St7789Full.RED);
                tft.drawLine(0, 0, 239, 319, St7789Full.WHITE);
                tft.drawRect(20, 60, 50, 40, St7789Full.GREEN, false);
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
                tft.setGammaCurve(1);
                tft.setBrightness(255);
                tft.setFrameRate(15, false);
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
