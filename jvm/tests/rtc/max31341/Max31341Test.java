///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0
import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.rtc.Max31341Minimal;
import it.uhde.periph.chips.rtc.Max31341Full;

import java.util.Arrays;

public class Max31341Test {
    static int passed = 0, failed = 0;

    static void checkTrue(boolean cond, String label) {
        if (cond) { System.out.println("PASS " + label); passed++; }
        else      { System.out.println("FAIL " + label); failed++; }
    }

    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, Max31341Minimal.DEFAULT_ADDRESS)) {
            var rtc = new Max31341Minimal(connection);
            checkTrue(true, "construct_minimal");

            rtc.setDatetime(2027, 1, 1, 5, 12, 0, 0);
            Thread.sleep(1200);
            var dt = rtc.getDatetime();
            checkTrue(dt.year() == 2027 && dt.month() == 1 && dt.day() == 1 && dt.weekday() == 5, "datetime_roundtrip_date");
            checkTrue(dt.hour() == 12 && dt.minute() == 0 && dt.second() <= 3, "datetime_roundtrip_time");
            rtc.setDatetime(2105, 2, 28, 4, 23, 59, 59);
            Thread.sleep(1200);
            dt = rtc.getDatetime();
            checkTrue(dt.year() == 2105 && ((dt.month() == 2 && dt.day() == 28) || (dt.month() == 3 && dt.day() == 1)),
                    "datetime_century");

            var full = new Max31341Full(connection);
            checkTrue(full.revision() == 1, "revision");
            full.clearFlags();
            checkTrue(!full.oscillatorStopped(), "oscillator_running_after_set");

            full.writeRam(0, new byte[]{0x12, 0x34, 0x56});
            full.writeRam(60, new byte[]{(byte) 0xCA, (byte) 0xFE, 0x42, (byte) 0x99});
            checkTrue(Arrays.equals(new byte[]{0x12, 0x34, 0x56}, full.readRam(0, 3))
                    && Arrays.equals(new byte[]{(byte) 0xCA, (byte) 0xFE, 0x42, (byte) 0x99}, full.readRam(60, 4)),
                    "ram_roundtrip");

            var alarm = new Max31341Full.Alarm(null, 30, 6, 3, null);
            full.setAlarm(2, alarm);
            checkTrue(alarm.equals(full.getAlarm(2)), "alarm_roundtrip");
            full.disableAlarm(2);

            full.setAlarm(1, new Max31341Full.Alarm(null, null, null, null, null));  // once per second
            Thread.sleep(1200);
            checkTrue(full.alarmFlag(1), "alarm_flag_set");
            full.disableAlarm(1);

            full.setTimer(16, 16, false);                                            // 1 s
            Thread.sleep(1300);
            checkTrue((full.clearFlags() & Max31341Full.SOURCE_TIMER) != 0, "timer_flag_set");
            full.stopTimer();
            int count = full.readTimer();
            checkTrue(count == 0 || count == 16, "timer_stopped");
        }

        System.out.printf("===DONE: %d passed, %d failed===%n", passed, failed);
        System.exit(failed == 0 ? 0 : 1);
    }
}
