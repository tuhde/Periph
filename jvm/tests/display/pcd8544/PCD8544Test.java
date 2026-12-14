///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-java:${periph.version:RELEASE}

import it.uhde.periph.connection.DisplayConnection;
import it.uhde.periph.connection.SysfsOutputPin;
import it.uhde.periph.connection.WireMode;
import it.uhde.periph.chips.display.PCD8544Full;

// Hardware smoke test: the picture itself is verified by eye (see the demo example).
// Wiring as in the examples: SPI0 CE0, DC=GPIO25, RST=GPIO17 (no BUSY line, no backlight).
public class PCD8544Test {

    static int passed = 0;
    static int failed = 0;

    static void checkTrue(String label, boolean condition) {
        if (condition) { System.out.println("PASS " + label); passed++; }
        else           { System.out.println("FAIL " + label); failed++; }
    }

    interface Action {
        void run() throws Exception;
    }

    static boolean rejects(Action action) throws Exception {
        try {
            action.run();
        } catch (IllegalArgumentException e) {
            return true;
        }
        return false;
    }

    public static void main(String[] args) throws Exception {
        int dcGpio   = Integer.parseInt(System.getenv().getOrDefault("DISPLAY_DC", "25"));
        int resGpio  = Integer.parseInt(System.getenv().getOrDefault("DISPLAY_RES", "17"));

        try (var connection = DisplayConnection.hardware(0, 0, 4_000_000, new SysfsOutputPin(dcGpio),
                new SysfsOutputPin(resGpio), null, WireMode.SIMPLEX)) {
            var lcd = new PCD8544Full(connection);
            checkTrue("init_valid", true);
            lcd.drawRect(0, 0, 84, 48, true, false);
            checkTrue("framebuffer_readback", lcd.getPixel(0, 0) && !lcd.getPixel(5, 5));
            checkTrue("contrast_range_rejected", rejects(() -> lcd.setContrast(91)));
            checkTrue("bias_range_rejected", rejects(() -> lcd.setBias(8)));

            boolean ok;
            try {
                lcd.drawLine(0, 0, 83, 47, true);
                lcd.show();
                lcd.showPage(0);
                lcd.setContrast(70);
                lcd.setContrast(60);
                lcd.setBias(4);
                lcd.setBias(3);
                lcd.setTempCoefficient(2);
                lcd.setTempCoefficient(0);
                lcd.setInvert(true);
                lcd.setInvert(false);
                lcd.setAllOn(true);
                lcd.setAllOn(false);
                lcd.setDisplay(false);
                lcd.setDisplay(true);
                lcd.sleep();
                lcd.wake();
                lcd.refresh();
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
