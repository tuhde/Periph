///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.DisplayConnection;
import it.uhde.periph.connection.PollingInputPin;
import it.uhde.periph.connection.SysfsOutputPin;
import it.uhde.periph.connection.WireMode;
import it.uhde.periph.chips.display.Il0376fFull;

// Hardware smoke test: needs a panel, show() waits for the real refresh (tens of seconds).
// Wiring as in the examples: SPI0 CE0, DC=GPIO25, RST=GPIO17, BUSY_N=GPIO24.
public class Il0376fTest {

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
                new SysfsOutputPin(resGpio), new PollingInputPin("/dev/gpiochip0", busyLine), WireMode.SIMPLEX)) {
            var epd = new Il0376fFull(connection, new byte[120]); // placeholder waveform: replace with the vendor's LUTs
            checkTrue("init_valid", true);

            epd.clear(Il0376fFull.WHITE);
            epd.setPixel(1, 1, Il0376fFull.BLACK);
            checkTrue("pixel_black_readback", epd.getPixel(1, 1) == Il0376fFull.BLACK);
            epd.setPixel(3, 1, Il0376fFull.WHITE);
            checkTrue("pixel_white_readback", epd.getPixel(3, 1) == Il0376fFull.WHITE);
            epd.drawRect(0, 0, 200, 300, Il0376fFull.BLACK, false);
            epd.drawLine(0, 0, 199, 299, Il0376fFull.BLACK);
            checkTrue("drawing_accepted", epd.getPixel(0, 0) == Il0376fFull.BLACK);

            boolean shown;
            try { epd.show(); shown = true; } catch (java.io.IOException e) { shown = false; }
            checkTrue("show_completes", shown);
            epd.sleep();
            checkTrue("sleep_accepted", true);
        } catch (java.io.IOException e) {
            checkTrue("init_valid", false);
        }
        System.out.println("===DONE: " + passed + " passed, " + failed + " failed===");
        System.exit(failed == 0 ? 0 : 1);
    }
}
