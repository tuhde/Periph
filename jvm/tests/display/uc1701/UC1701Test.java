///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-java:${periph.version:RELEASE}

import it.uhde.periph.connection.DisplayConnection;
import it.uhde.periph.connection.SysfsOutputPin;
import it.uhde.periph.connection.WireMode;
import it.uhde.periph.chips.display.UC1701Full;

// Hardware smoke test: the picture itself is verified by eye (see the demo example).
// Wiring as in the examples: SPI0 CE0, CD=GPIO25, RST=GPIO17 (no BUSY line, no backlight).
public class UC1701Test {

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
            var lcd = new UC1701Full(connection);
            checkTrue("init_valid", true);
            checkTrue("geometry_102x64", lcd.width() == 102 && lcd.height() == 64);
            lcd.drawRect(0, 0, 102, 64, true, false);
            checkTrue("framebuffer_readback", lcd.getPixel(0, 0) && !lcd.getPixel(5, 5));
            checkTrue("contrast_range_rejected", rejects(() -> lcd.setContrast(64)));
            checkTrue("ratio_rejected", rejects(() -> lcd.setResistorRatio(8)));

            boolean ok;
            try {
                lcd.drawLine(0, 0, 101, 63, true);
                lcd.show();
                lcd.showPage(0);
                lcd.writeIcons(new byte[102]);
                lcd.setContrast(30);
                lcd.setContrast(16);
                lcd.setResistorRatio(6);
                lcd.setResistorRatio(7);
                lcd.setTempCompensation(-0.05);
                lcd.setTempCompensation(-0.11);
                lcd.setBias(7);
                lcd.setBias(9);
                lcd.setInvert(true);
                lcd.setInvert(false);
                lcd.setAllOn(true);
                lcd.setAllOn(false);
                lcd.setFlip(true, true);
                lcd.setFlip(false, false);
                lcd.setStartLine(16);
                lcd.setStartLine(0);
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
