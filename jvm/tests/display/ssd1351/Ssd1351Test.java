///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.DisplayConnection;
import it.uhde.periph.connection.SysfsOutputPin;
import it.uhde.periph.connection.WireMode;
import it.uhde.periph.chips.display.Ssd1351Full;
import it.uhde.periph.chips.display.Ssd1351Minimal;

// Hardware smoke test: the picture itself is verified by eye (see the demo example).
// Wiring as in the examples: SPI0 CE0, DC=GPIO25, RST=GPIO17 (no BUSY line).
public class Ssd1351Test {

    static int passed = 0;
    static int failed = 0;

    static void checkTrue(String label, boolean condition) {
        if (condition) { System.out.println("PASS " + label); passed++; }
        else           { System.out.println("FAIL " + label); failed++; }
    }

    public static void main(String[] args) throws Exception {
        int dcGpio   = Integer.parseInt(System.getenv().getOrDefault("DISPLAY_DC", "25"));
        int resGpio  = Integer.parseInt(System.getenv().getOrDefault("DISPLAY_RES", "17"));

        try (var connection = DisplayConnection.hardware(0, 0, 8000000, new SysfsOutputPin(dcGpio),
                new SysfsOutputPin(resGpio), null, WireMode.SIMPLEX)) {
            var epd = new Ssd1351Full(connection, 128, 128, 0x44);
            checkTrue("init_valid", true);

            epd.clear(Ssd1351Minimal.BLUE);
            checkTrue("clear_readback", epd.getPixel(0, 0) == Ssd1351Minimal.BLUE && epd.getPixel(127, 127) == Ssd1351Minimal.BLUE);
            epd.setPixel(5, 6, Ssd1351Minimal.RED);
            checkTrue("pixel_readback", epd.getPixel(5, 6) == Ssd1351Minimal.RED);
            epd.drawRect(10, 10, 20, 10, Ssd1351Minimal.GREEN, true);
            checkTrue("draw_rect_fill", epd.getPixel(15, 15) == Ssd1351Minimal.GREEN);
            epd.drawLine(0, 0, 127, 127, Ssd1351Minimal.WHITE);
            checkTrue("draw_line_endpoints", epd.getPixel(0, 0) == Ssd1351Minimal.WHITE && epd.getPixel(127, 127) == Ssd1351Minimal.WHITE);

            boolean ok;
            try {
                epd.show();
                epd.showRegion(8, 8, 32, 16);
                epd.setContrast(0x80, 0x80, 0x80);
                epd.setMasterContrast(8);
                epd.setDisplayMode(Ssd1351Full.MODE_INVERSE);
                epd.setDisplayMode(Ssd1351Full.MODE_NORMAL);
                epd.setFlip(false, false);
                epd.setColorOrder(true);
                epd.setStartLine(0);
                epd.scrollHorizontal(true, 1, 0, 128, 1);
                epd.scrollStart();
                epd.scrollStop();
                epd.sleep(false);
                epd.wake();
                epd.displayOff();
                epd.displayOn();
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
