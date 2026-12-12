///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.rtc.PCF8573Minimal;
import it.uhde.periph.chips.rtc.PCF8573Full;

public class PCF8573Test {
    static int passed = 0, failed = 0;

    static void checkTrue(boolean cond, String label) {
        if (cond) { System.out.println("PASS " + label); passed++; }
        else      { System.out.println("FAIL " + label); failed++; }
    }

    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));
        int addr = Integer.decode(System.getenv().getOrDefault("I2C_ADDR", "0x68"));

        try (var connection = new I2CConnection(bus, addr)) {
            var rtc = new PCF8573Minimal(connection);
            rtc.setTime(9, 23, 12, 0);
            checkTrue(new PCF8573Minimal.Time(9, 23, 12, 0).equals(rtc.getTime()), "time_roundtrip");

            var full = new PCF8573Full(connection);
            checkTrue(!full.powerFailed(), "power_failed_clear_after_set_time");

            full.setAlarm(12, 31, 6, 15);
            checkTrue(new PCF8573Minimal.Time(12, 31, 6, 15).equals(full.getAlarm()), "alarm_roundtrip");
            full.setCompareDate(false);
            checkTrue(full.readFlags().noda(), "noda_set");
            full.setCompareDate(true);
            checkTrue(!full.readFlags().noda(), "noda_reset");
            full.clearAlarmFlag();
            checkTrue(!full.alarmFlag(), "alarm_flag_clear");

            full.setDay(29);
            checkTrue(full.getTime().day() == 29, "set_day");
            full.clearPowerFailed();
            var t = full.getTime();
            checkTrue(t.month() == 9 && t.day() == 29, "time_kept_after_clear_power_failed");
            full.resetPrescaler();
        }

        System.out.printf("===DONE: %d passed, %d failed===%n", passed, failed);
        if (failed > 0) System.exit(1);
    }
}
