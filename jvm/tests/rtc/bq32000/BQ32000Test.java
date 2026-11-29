///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-java:1.6.1

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.rtc.BQ32000Minimal;
import it.uhde.periph.chips.rtc.BQ32000Full;

public class BQ32000Test {
    static int passed = 0, failed = 0;

    static void checkTrue(boolean cond, String label) {
        if (cond) { System.out.println("PASS " + label); passed++; }
        else      { System.out.println("FAIL " + label); failed++; }
    }

    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, BQ32000Minimal.DEFAULT_ADDRESS)) {
            var rtc = new BQ32000Minimal(connection);
            checkTrue(true, "construct_minimal");

            rtc.setDatetime(2026, 11, 28, 6, 12, 0, 0);
            var dt = rtc.getDatetime();
            checkTrue(dt.year() == 2026 && dt.month() == 11 && dt.day() == 28 && dt.weekday() == 6, "datetime_roundtrip_date");
            checkTrue(dt.hour() == 12 && dt.minute() == 0 && dt.second() <= 2, "datetime_roundtrip_time");

            var full = new BQ32000Full(connection);
            checkTrue(!full.oscillatorFailed(), "oscillator_fail_cleared_by_set_datetime");

            full.setCentury(true, 1);
            checkTrue(new BQ32000Full.Century(true, 1).equals(full.getCentury()), "century_roundtrip");
            checkTrue(full.getDatetime().hour() == 12, "century_keeps_hour");
            full.setCentury(false, 0);

            full.setCalibration(12.2);
            checkTrue(Math.abs(full.getCalibration() - 12.207) < 0.01, "calibration_positive");
            full.setCalibration(-20);
            checkTrue(Math.abs(full.getCalibration() + 20.345) < 0.01, "calibration_negative");
            full.setCalibration(0);

            full.setIrq(false);
            checkTrue((full.readRegister(0x07) & 0xC0) == 0x00, "irq_low");
            full.setIrq(true);
            checkTrue((full.readRegister(0x07) & 0xC0) == 0x80, "irq_high");

            full.disableTrickleCharge();
            checkTrue((full.readRegister(0x09) & 0x0F) == 0x0A && (full.readRegister(0x08) & 0x20) == 0, "trickle_disabled");
        }

        System.out.println("===DONE: " + passed + " passed, " + failed + " failed===");
        if (failed > 0) System.exit(1);
    }
}
