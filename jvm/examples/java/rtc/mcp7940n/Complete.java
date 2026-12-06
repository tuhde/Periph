///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2
import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.rtc.MCP7940NFull;
import it.uhde.periph.chips.rtc.MCP7940NFull.Alarm;
import it.uhde.periph.chips.rtc.MCP7940NFull.AlarmMatch;

import java.nio.charset.StandardCharsets;

public class Complete {
    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, MCP7940NFull.DEFAULT_ADDRESS)) {         // open I²C bus, fixed device address, (bus, address) → I2CConnection
            var rtc = new MCP7940NFull(connection);                                           // Create MCP7940N Full driver, (connection) → MCP7940NFull
                                                                                             // reads RTCSEC/RTCWKDAY; no writes

            boolean failed = rtc.powerFailed();                                              // Read PWRFAIL, () → boolean
            var stamps = rtc.readPowerFailTimes();                                           // Read time-stamps, () → PowerFailTimes
                                                                                             // month, day, hour, minute; zero when PWRFAIL is clear
            rtc.clearPowerFail();                                                            // PWRFAIL = 0, () → void
                                                                                             // also resets the time-stamps

            rtc.setDatetime(2027, 1, 1, 5, 12, 0, 0);                                        // Write date/time, (year, month, day, weekday, hour, minute, second) → void
                                                                                             // 24-hour mode, ST = 1; weekday 0 = Sunday; clears PWRFAIL
            var dt = rtc.getDatetime();                                                      // Read date/time, () → DateTime
            boolean leap = rtc.isLeapYear();                                                 // Read LPYR, () → boolean

            rtc.enableBattery(true);                                                         // VBATEN, (on) → void
                                                                                             // without it the clock stops when VCC fails
            rtc.stopOscillator();                                                            // ST = 0, () → void
            rtc.startOscillator();                                                           // ST = 1, () → void
            boolean running = rtc.oscillatorRunning();                                       // Read OSCRUN, () → boolean

            rtc.setAlarm(0, new Alarm(30, 0, 12, 5, 1, 1, AlarmMatch.ALL, false));           // Program alarm, (index, Alarm) → void
                                                                                             // clears ALMxIF and sets ALMxEN; match selects the compared fields
            rtc.setAlarm(1, new Alarm(0, 15, 0, 0, 1, 1, AlarmMatch.MINUTES, true));         // activeHigh sets ALMPOL, shared by both alarms
            var alarm0 = rtc.getAlarm(0);                                                    // Decode alarm, (index) → AlarmStatus
            boolean flag = rtc.alarmFlag(0);                                                 // Read ALMxIF, (index) → boolean
            rtc.clearAlarmFlag(0);                                                           // ALMxIF = 0, (index) → void
            rtc.disableAlarm(1);                                                             // ALMxEN = 0, (index) → void

            rtc.setSquareWave(1);                                                            // MFP square wave, (frequencyHz: 1/4096/8192/32768/64/null) → void
                                                                                             // clears both alarm enables; 64 = coarse-trim output
            rtc.setSquareWave(null);                                                         // SQWEN = 0
            rtc.disableAlarm(0);
            rtc.setOutput(true);                                                             // MFP general-purpose output, (level) → void
                                                                                             // only with SQWEN = 0 and both alarms off

            rtc.setTrim(10.0, false);                                                        // Digital trim, (ppm, coarse) → void
                                                                                             // ≈ 1.017 ppm per step, ±129 ppm; positive = add clocks
            double trim = rtc.getTrim();                                                     // Read trim, () → double ppm
            rtc.useExternalClock(false);                                                     // EXTOSC, (on) → void

            rtc.writeSram(0, "Periph".getBytes(StandardCharsets.US_ASCII));                  // Write SRAM, (address: 0..63, data) → void
            byte[] sram = rtc.readSram(0, 6);                                                // Read SRAM, (address, length) → byte[]

            rtc.onInterrupt(f -> System.out.printf("alarm flags 0x%02X%n", f));              // Subscribe, (callback) → void
                                                                                             // MFP edge per ALMPOL, else 1 s polling thread
            int both = MCP7940NFull.SOURCE_ALARM0 | MCP7940NFull.SOURCE_ALARM1;
            rtc.enableInterrupt(both);                                                       // ALMxEN = 1, SQWEN = 0, (source) → void
            int flags = rtc.pollInterrupt();                                                 // Read and clear alarm flags, () → int
            rtc.disableInterrupt(both);                                                      // ALMxEN = 0, (source) → void
            rtc.offInterrupt();                                                              // Unsubscribe, () → void

            System.out.println("power failed " + failed + " " + stamps);
            System.out.println("datetime " + dt + " leap " + leap + " running " + running + " alarm0 " + alarm0 + " flag " + flag);
            System.out.printf("trim %.2f ppm sram %s flags 0x%02X%n", trim, new String(sram, StandardCharsets.US_ASCII), flags);
        }
    }
}
