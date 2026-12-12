///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0
import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.rtc.MCP7940NFull;
import it.uhde.periph.chips.rtc.MCP7940NFull.Alarm;
import it.uhde.periph.chips.rtc.MCP7940NFull.AlarmMatch;

import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicInteger;

public class Demo {
    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, MCP7940NFull.DEFAULT_ADDRESS)) {         // open I²C bus, fixed device address, (bus, address) → I2CConnection
            var rtc = new MCP7940NFull(connection);                                           // Create MCP7940N Full driver, (connection) → MCP7940NFull

            // --- Power-fail time-stamps ---
            // Read them first: writing the weekday register (setDatetime, enableBattery)
            // clears PWRFAIL and the stamps.
            if (rtc.powerFailed()) {                                                         // Read PWRFAIL, () → boolean
                System.out.println("power failed: " + rtc.readPowerFailTimes());            // Read time-stamps, () → PowerFailTimes
            } else {
                System.out.println("no power failure logged");
            }

            // --- Set the clock from the host and start the oscillator ---
            var now = LocalDateTime.now();
            rtc.setDatetime(now.getYear(), now.getMonthValue(), now.getDayOfMonth(),          // Write date/time, ST = 1, (year, month, day, weekday, hour, minute, second) → void
                    now.getDayOfWeek().getValue() % 7, now.getHour(), now.getMinute(), now.getSecond());
            rtc.enableBattery(true);                                                         // VBATEN = 1: keep time on VBAT, (on) → void
            long t0 = System.currentTimeMillis();
            while (!rtc.oscillatorRunning() && System.currentTimeMillis() - t0 < 5000) {      // Read OSCRUN, () → boolean
                Thread.sleep(100);
            }
            System.out.println("oscillator running: " + rtc.oscillatorRunning());

            // --- The running clock ---
            for (int i = 0; i < 10; i++) {
                var dt = rtc.getDatetime();                                                  // Read date/time, () → DateTime
                System.out.printf("%04d-%02d-%02d %02d:%02d:%02d%n", dt.year(), dt.month(), dt.day(), dt.hour(), dt.minute(), dt.second());
                Thread.sleep(1000);
            }

            // --- Two alarms through the interrupt callback ---
            // Alarm 0 at the next full minute (minutes match), alarm 1 at the next second.
            var t = rtc.getDatetime();
            rtc.setAlarm(0, new Alarm(0, (t.minute() + 1) % 60, 0, 0, 1, 1, AlarmMatch.MINUTES, false));  // Program alarm, (index, Alarm) → void
            rtc.setAlarm(1, new Alarm((t.second() + 1) % 60, 0, 0, 0, 1, 1, AlarmMatch.SECONDS, false));
            System.out.println("alarm 0: " + rtc.getAlarm(0));                               // Decode alarm, (index) → AlarmStatus
            var seen = new AtomicInteger();
            rtc.onInterrupt(f -> seen.accumulateAndGet(f, (a, b) -> a | b));                  // Subscribe, (callback) → void
            int both = MCP7940NFull.SOURCE_ALARM0 | MCP7940NFull.SOURCE_ALARM1;
            rtc.enableInterrupt(both);                                                       // ALMxEN = 1, SQWEN = 0, (source) → void
            t0 = System.currentTimeMillis();
            while (seen.get() != both && System.currentTimeMillis() - t0 < 65000) {
                Thread.sleep(500);
            }
            System.out.println("alarm 0 fired: " + ((seen.get() & MCP7940NFull.SOURCE_ALARM0) != 0)
                    + " alarm 1 fired: " + ((seen.get() & MCP7940NFull.SOURCE_ALARM1) != 0));
            rtc.offInterrupt();                                                              // Unsubscribe, () → void
            rtc.disableInterrupt(both);                                                      // ALMxEN = 0, (source) → void

            // --- Battery-backed SRAM: a counter that survives VCC loss ---
            int count = (rtc.readSram(0, 1)[0] + 1) & 0xFF;                                  // Read SRAM, (address, length) → byte[]
            rtc.writeSram(0, new byte[]{(byte) count});                                      // Write SRAM, (address, data) → void
            System.out.println("SRAM counter: " + count);

            // --- Digital trimming ---
            rtc.setTrim(10.0, false);                                                        // +10 ppm (add clocks), (ppm, coarse) → void
            System.out.printf("trim: %.2f ppm%n", rtc.getTrim());                            // Read trim, () → double
        }
    }
}
