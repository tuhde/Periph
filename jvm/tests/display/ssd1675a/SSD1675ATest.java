///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.DisplayConnection;
import it.uhde.periph.connection.PollingInputPin;
import it.uhde.periph.connection.SysfsOutputPin;
import it.uhde.periph.connection.WireMode;
import it.uhde.periph.chips.display.SSD1675AFull;

// Hardware smoke test: needs a panel, show() waits for the real refresh (several seconds).
// Wiring as in the examples: SPI0 CE0, DC=GPIO25, RST=GPIO17, BUSY=GPIO24.
public class SSD1675ATest {

    static int passed = 0;
    static int failed = 0;

    static void checkTrue(String label, boolean condition) {
        if (condition) { System.out.println("PASS " + label); passed++; }
        else           { System.out.println("FAIL " + label); failed++; }
    }

    public static void main(String[] args) throws Exception {
        int dcGpio   = Integer.parseInt(System.getenv().getOrDefault("DISPLAY_DC", "25"));
        int resGpio  = Integer.parseInt(System.getenv().getOrDefault("DISPLAY_RES", "17"));
        int busyLine = Integer.parseInt(System.getenv().getOrDefault("DISPLAY_BUSY", "24"));

        try (var connection = DisplayConnection.hardware(0, 0, 4000000, new SysfsOutputPin(dcGpio),
                new SysfsOutputPin(resGpio), new PollingInputPin("/dev/gpiochip0", busyLine), WireMode.SIMPLEX).withResetTiming(10000, 10)) {
            var epd = new SSD1675AFull(connection, 160, 296, 30000L);
            checkTrue("init_valid", true);

            epd.clear(SSD1675AFull.WHITE);
            epd.setPixel(1, 1, SSD1675AFull.BLACK);
            checkTrue("pixel_black_readback", epd.getPixel(1, 1) == SSD1675AFull.BLACK);
            epd.setPixel(3, 1, SSD1675AFull.RED);
            checkTrue("pixel_red_readback", epd.getPixel(3, 1) == SSD1675AFull.RED);
            epd.drawRect(0, 0, 160, 296, SSD1675AFull.BLACK, false);
            epd.drawLine(0, 0, 159, 295, SSD1675AFull.BLACK);
            checkTrue("drawing_accepted", epd.getPixel(0, 0) == SSD1675AFull.BLACK);

            boolean shown;
            try { epd.show(); shown = true; } catch (java.io.IOException e) { shown = false; }
            checkTrue("show_completes", shown);
            epd.showRegion(8, 8, 32, 32);
            checkTrue("show_region_completes", true);
            epd.sleep(true);
            checkTrue("sleep_accepted", true);
            epd.wake();
            epd.sleep(true);
            checkTrue("wake_completes", true);
        } catch (java.io.IOException e) {
            checkTrue("init_valid", false);
        }
        System.out.println("===DONE: " + passed + " passed, " + failed + " failed===");
        System.exit(failed == 0 ? 0 : 1);
    }
}
