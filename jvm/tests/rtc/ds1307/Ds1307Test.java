///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.rtc.Ds1307Minimal;
import it.uhde.periph.chips.rtc.Ds1307Full;

import java.util.Arrays;

public class Ds1307Test {
    static int passed = 0, failed = 0;

    static void checkTrue(boolean cond, String label) {
        if (cond) { System.out.println("PASS " + label); passed++; }
        else      { System.out.println("FAIL " + label); failed++; }
    }

    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, Ds1307Minimal.DEFAULT_ADDRESS)) {
            var rtc = new Ds1307Minimal(connection);
            checkTrue(true, "construct_minimal");

            rtc.setDatetime(2026, 11, 29, 7, 12, 0, 0);
            var dt = rtc.getDatetime();
            checkTrue(dt.year() == 2026 && dt.month() == 11 && dt.day() == 29 && dt.weekday() == 7, "datetime_roundtrip_date");
            checkTrue(dt.hour() == 12 && dt.minute() == 0 && dt.second() <= 2, "datetime_roundtrip_time");

            var full = new Ds1307Full(connection);
            checkTrue(full.isRunning() && full.valid(), "running_after_set_datetime");

            full.halt();
            checkTrue(!full.isRunning(), "halted");
            full.start();
            checkTrue(full.isRunning(), "restarted");

            full.setTime(21, 15, 0);
            var t = full.getTime();
            checkTrue(t.hour() == 21 && t.minute() == 15 && t.second() <= 2, "time_roundtrip");
            full.setDate(2024, 2, 29, 4);
            checkTrue(new Ds1307Full.Date(2024, 2, 29, 4).equals(full.getDate()), "date_roundtrip");

            full.setHourMode(true);
            checkTrue(full.getTime().hour() == 21, "hour_mode_12h_keeps_hour");
            full.setHourMode(false);
            checkTrue(full.getTime().hour() == 21, "hour_mode_24h_keeps_hour");

            full.setSquareWave(1);
            checkTrue((full.getControl() & 0x13) == 0x10, "square_wave_1hz");
            full.setOutput(true);
            checkTrue((full.getControl() & 0x90) == 0x80, "output_high");
            full.setOutput(false);
            checkTrue((full.getControl() & 0x90) == 0x00, "output_low");

            full.writeRam(0, "Periph".getBytes());
            checkTrue(Arrays.equals("Periph".getBytes(), full.readRam(0, 6)), "ram_roundtrip");
            full.writeRam(55, new byte[]{0x5A});
            checkTrue(full.readRam(55, 1)[0] == 0x5A, "ram_last_byte");
        }

        System.out.printf("===DONE: %d passed, %d failed===%n", passed, failed);
        System.exit(failed == 0 ? 0 : 1);
    }
}
