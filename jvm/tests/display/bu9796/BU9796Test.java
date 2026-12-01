///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-java:1.6.1

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.display.BU9796Minimal;
import it.uhde.periph.chips.display.BU9796Full;

public class BU9796Test {
    static int passed = 0, failed = 0;

    static void checkTrue(boolean cond, String label) {
        if (cond) { System.out.println("PASS " + label); passed++; }
        else      { System.out.println("FAIL " + label); failed++; }
    }

    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));
        int addr = Integer.decode(System.getenv().getOrDefault("I2C_ADDR", "0x3E"));

        try (var connection = new I2CConnection(bus, addr)) {
            var lcd = new BU9796Minimal(connection);
            checkTrue(true, "init");
            lcd.setSegment(0, 0, true);
            lcd.setSegment(14, 7, true);
            lcd.writeRaw(5, new byte[] {(byte) 0xFF, (byte) 0x81});
            lcd.update();
            lcd.clear();
            checkTrue(true, "write_segments");

            var full = new BU9796Full(connection);
            checkTrue((full.readRegister(2) & 0x04) != 0, "reg2_display_on");
            checkTrue((full.readRegister(2) & 0x30) == 0x20, "reg2_fixed_bits");

            full.setContrast(17);
            checkTrue((full.readRegister(1) & 0x1F) == 17, "reg1_evr");
            full.setContrast(0);
            checkTrue((full.readRegister(1) & 0x1F) == 0, "reg1_evr_zero");

            full.setDuty(false);
            boolean dutyQuarter = (full.readRegister(1) & 0x40) != 0;
            full.setDuty(true);
            checkTrue(dutyQuarter && (full.readRegister(1) & 0x40) == 0, "reg1_duty");

            full.setFrameRate(233);
            checkTrue((full.readRegister(1) & 0x80) != 0, "reg1_frsel");
            full.setFrameRate(50);
            checkTrue((full.readRegister(2) >> 6) == 3 && (full.readRegister(1) & 0x80) == 0, "reg2_frame_frequency");
            full.setFrameRate(80);

            full.allPixels(BU9796Full.AllPixels.ON);
            checkTrue((full.readRegister(2) & 0x03) == 0x02, "reg2_apon");
            full.allPixels(BU9796Full.AllPixels.OFF);
            checkTrue((full.readRegister(2) & 0x03) == 0x01, "reg2_apoff");
            full.allPixels(BU9796Full.AllPixels.NORMAL);
            checkTrue((full.readRegister(2) & 0x03) == 0, "reg2_normal");

            full.setInversion(true);
            int line = full.readRegister(2) & 0x08;
            full.setInversion(false);
            checkTrue(line != (full.readRegister(2) & 0x08), "reg2_waveform_toggles");

            full.displayOff();
            checkTrue((full.readRegister(2) & 0x04) == 0, "reg2_display_off");
            full.displayOn();

            full.setSegment(4, 3, true);
            checkTrue(full.getPixel(4, 3) && !full.getPixel(4, 2), "get_pixel");

            full.softwareReset();
            checkTrue((full.readRegister(2) & 0x04) == 0, "software_reset_display_off");
            full.update();
            full.displayOn();
            checkTrue((full.readRegister(2) & 0x04) != 0, "display_on_after_reset");
            full.displayOff();
        }

        System.out.printf("===DONE: %d passed, %d failed===%n", passed, failed);
        if (failed > 0) System.exit(1);
    }
}
