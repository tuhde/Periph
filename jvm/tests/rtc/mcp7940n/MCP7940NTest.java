///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-java:1.6.1
import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.rtc.MCP7940NMinimal;
import it.uhde.periph.chips.rtc.MCP7940NFull;

import java.util.Arrays;

public class MCP7940NTest {
    static int passed = 0, failed = 0;

    static void checkTrue(boolean cond, String label) {
        if (cond) { System.out.println("PASS " + label); passed++; }
        else      { System.out.println("FAIL " + label); failed++; }
    }

    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, MCP7940NMinimal.DEFAULT_ADDRESS)) {
            var rtc = new MCP7940NMinimal(connection);
            checkTrue(true, "construct_minimal");

            rtc.setDatetime(2027, 1, 1, 5, 12, 0, 0);
            Thread.sleep(1200);
            var dt = rtc.getDatetime();
            checkTrue(dt.year() == 2027 && dt.month() == 1 && dt.day() == 1 && dt.weekday() == 5, "datetime_roundtrip_date");
            checkTrue(dt.hour() == 12 && dt.minute() == 0 && dt.second() >= 1 && dt.second() <= 3, "datetime_roundtrip_time");

            var full = new MCP7940NFull(connection);
            checkTrue(full.oscillatorRunning(), "oscillator_running");
            full.enableBattery(true);
            checkTrue(full.getDatetime().weekday() == 5, "battery_keeps_weekday");

            full.setDatetime(2028, 2, 29, 2, 23, 59, 59);
            checkTrue(full.isLeapYear(), "leap_year");

            full.writeSram(0, new byte[]{0x12, 0x34, 0x56});
            full.writeSram(60, new byte[]{(byte) 0xCA, (byte) 0xFE, 0x42, (byte) 0x99});
            checkTrue(Arrays.equals(full.readSram(0, 3), new byte[]{0x12, 0x34, 0x56})
                    && Arrays.equals(full.readSram(60, 4), new byte[]{(byte) 0xCA, (byte) 0xFE, 0x42, (byte) 0x99}),
                    "sram_roundtrip");

            full.setAlarm(0, new MCP7940NFull.Alarm(0, 30, 6, 3, 15, 7, MCP7940NFull.AlarmMatch.ALL, false));
            var a = full.getAlarm(0);
            checkTrue(a.second() == 0 && a.minute() == 30 && a.hour() == 6 && a.weekday() == 3 && a.date() == 15
                    && a.month() == 7 && a.match() == MCP7940NFull.AlarmMatch.ALL && a.enabled(), "alarm_roundtrip");
            full.disableAlarm(0);

            var now = full.getDatetime();
            full.setAlarm(1, new MCP7940NFull.Alarm((now.second() + 1) % 60, 0, 0, 0, 1, 1,
                    MCP7940NFull.AlarmMatch.SECONDS, false));
            Thread.sleep(1500);
            checkTrue((full.pollInterrupt() & MCP7940NFull.SOURCE_ALARM1) != 0, "alarm_flag_set");
            checkTrue(!full.alarmFlag(1), "alarm_flag_cleared");
            full.disableAlarm(1);

            full.setTrim(10.0, false);
            double trim = full.getTrim();
            checkTrue(trim > 10.07 && trim < 10.27, "trim_roundtrip");
            full.setTrim(0.0, false);
        }

        System.out.printf("===DONE: %d passed, %d failed===%n", passed, failed);
        System.exit(failed == 0 ? 0 : 1);
    }
}
