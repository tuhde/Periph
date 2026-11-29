///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.0
//DEPS it.uhde:periph-java:1.6.0
import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.rtc.Ds1371Full;
import it.uhde.periph.chips.rtc.Ds1371Minimal;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public class Demo {
    static String iso(Ds1371Minimal.DateTime dt) {
        return String.format("%04d-%02d-%02dT%02d:%02d:%02dZ",
                dt.year(), dt.month(), dt.day(), dt.hour(), dt.minute(), dt.second());
    }

    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, Ds1371Full.DEFAULT_ADDRESS)) {         // open I²C bus, fixed device address, (bus, address) → I2CConnection
            var rtc = new Ds1371Full(connection);                                           // Create DS1371 Full driver, (connection) → Ds1371Full

            // --- A stopped oscillator means the counter is meaningless ---
            // OSF is set at first power-up and after any oscillator stop. The counter
            // has no epoch of its own, so seed it with the host's Unix time.
            if (rtc.oscillatorStopped()) {                                                  // Read OSF, () → boolean
                rtc.setSeconds(System.currentTimeMillis() / 1000);                          // Write counter, (seconds) → void
                System.out.println("oscillator was stopped - counter set from host time");
            }

            // --- Elapsed-time clock: the counter is plain Unix time ---
            for (int i = 0; i < 10; i++) {
                System.out.println(rtc.getSeconds() + "  " + iso(rtc.getDatetime()));        // Read counter, () → long; read UTC date/time, () → DateTime
                Thread.sleep(1000);
            }

            // --- 1 Hz square wave on SQW/INT (restarted by every counter write) ---
            rtc.setSquareWave(1);                                                           // Square wave, (frequencyHz) → void
            System.out.printf("1 Hz square wave on SQW/INT, CONTROL=0x%02X%n", rtc.getControl()); // Read CONTROL, () → int
            Thread.sleep(3000);

            // --- Periodic alarm: AF every 5 s, SQW/INT low until cleared ---
            var fired = new CountDownLatch(1);
            rtc.onInterrupt(status -> fired.countDown());                                   // Subscribe, (callback) → void
            rtc.setAlarm(5, true);                                                          // Periodic alarm, (seconds, enableInterrupt) → void
            rtc.enableInterrupt(Ds1371Full.SOURCE_ALARM);                                   // Alarm mode + INTCN/AIE/WACE, (source) → void
            System.out.println(fired.await(7, TimeUnit.SECONDS) ? "alarm fired" : "alarm did not fire");
            rtc.offInterrupt();                                                             // Unsubscribe, () → void
            if ((rtc.pollInterrupt() & Ds1371Full.STATUS_ALARM) != 0) {                     // Read STATUS and clear AF, () → int
                System.out.println("AF was still set - cleared");
            }
            if (rtc.alarmFlag()) rtc.clearAlarmFlag();                                      // Read AF, () → boolean; clear AF, () → void
            rtc.disableInterrupt(Ds1371Full.SOURCE_ALARM);                                  // Clear AIE/WACE/INTCN, (source) → void

            // --- Watchdog: 2048 ticks = 0.5 s, fed three times, then left to expire ---
            rtc.setWatchdog(2048);                                                          // Arm watchdog, (ticks) → void
            for (int i = 0; i < 3; i++) {
                Thread.sleep(200);
                rtc.feedWatchdog();                                                         // Reload watchdog, () → void
                System.out.println("fed watchdog, AF = " + rtc.alarmFlag());
            }
            System.out.println("watchdog seed " + rtc.getWatchdog() + " ticks");           // Read counter seed (also feeds), () → int
            Thread.sleep(600);
            System.out.println("watchdog expired, AF = " + rtc.alarmFlag());                // AF stays set during the 250 ms pulse
            Thread.sleep(300);
            System.out.println("after the 250 ms pulse, AF = " + rtc.alarmFlag());          // AF clears itself in watchdog mode
            rtc.disableInterrupt(Ds1371Full.SOURCE_WATCHDOG);                               // Clear AIE/WACE/INTCN, (source) → void

            // --- With the counter disabled its three bytes are RAM ---
            rtc.disableAlarm();                                                             // WACE = AIE = 0, () → void
            rtc.writeRam(new byte[]{(byte) 0xCA, (byte) 0xFE, 0x42});                       // Write RAM, (data[3]) → void
            byte[] ram = rtc.readRam();                                                     // Read RAM, () → byte[3]
            System.out.printf("RAM %02X %02X %02X%n", ram[0], ram[1], ram[2]);

            // --- Stopping the oscillator halts the counter and sets OSF ---
            rtc.stopOscillator();                                                           // EOSC = 1, () → void
            Thread.sleep(1000);
            System.out.println("OSF after stop: " + rtc.oscillatorStopped());
            rtc.startOscillator();                                                          // EOSC = 0, () → void
            rtc.clearOscillatorFlag();                                                      // Clear OSF, () → void
            System.out.println("OSF after restart and clear: " + rtc.oscillatorStopped());

            // --- setDatetime takes calendar fields instead of seconds ---
            rtc.setDatetime(2027, 1, 1, 5, 0, 0, 0);                                        // Write UTC date/time, (year, month, day, weekday, hour, minute, second) → void
            System.out.println("counter set to " + iso(rtc.getDatetime()));
        }
    }
}
