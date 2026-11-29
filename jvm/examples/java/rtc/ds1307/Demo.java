///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-java:1.6.1

// Demo for the DS1307 — a battery-backed clock with a scratch-pad RAM.
//
// Checks whether the clock holds a valid time and sets a fixed date and time if it was halted,
// prints the time every second for 10 s, switches to 12-hour mode and back, halts and restarts
// the oscillator, outputs a 1 Hz square wave and then a static high/low level on SQW/OUT,
// stores a short message in the battery-backed RAM and reads it back, and finally invites you
// to cycle the main supply to see that time and RAM survive on the backup cell (skipped unless
// --battery is passed).

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.rtc.Ds1307Full;

public class Demo {
    static void show(Ds1307Full rtc) throws Exception {
        var dt = rtc.getDatetime();                                                          // Read calendar clock, () → DateTime
        System.out.printf("%04d-%02d-%02d %02d:%02d:%02d%n",
                dt.year(), dt.month(), dt.day(), dt.hour(), dt.minute(), dt.second());
    }

    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));
        boolean battery = args.length > 0 && args[0].equals("--battery");

        try (var connection = new I2CConnection(bus, Ds1307Full.DEFAULT_ADDRESS)) {          // open I²C bus, fixed device address, (bus, address) → I2CConnection
            var rtc = new Ds1307Full(connection);                                            // Create DS1307 Full driver, (connection) → Ds1307Full

            // --- Is the stored time valid? ---
            // A fresh chip (or one whose backup cell was missing) powers up with CH = 1: the
            // oscillator is stopped and the time is meaningless. setDatetime writes all seven
            // registers in one transaction and clears CH, starting the clock.
            if (!rtc.valid()) {                                                              // Query time validity, () → boolean
                rtc.setDatetime(2026, 11, 29, 7, 12, 0, 0);                                  // Set calendar clock, (year, month, day, weekday 1=Mon…7=Sun, hour, minute, second) → void
                System.out.println("clock was halted: set to 2026-11-29 12:00:00");
            }
            System.out.println("running: " + rtc.isRunning());                               // Query oscillator, () → boolean

            // --- Watch it tick ---
            for (int i = 0; i < 10; i++) {
                show(rtc);
                Thread.sleep(1000);
            }

            // --- 12-hour mode ---
            // The chip can count in 12-hour AM/PM format; the driver still returns 0–23, so only
            // the raw HOURS register changes (bit 6 = 12-hour, bit 5 = PM).
            rtc.setHourMode(true);                                                           // Select 12/24-hour mode, (hour12) → void
            System.out.println("12-hour mode, time " + rtc.getTime());                       // Read the time, () → Time
            rtc.setHourMode(false);                                                          // Back to 24-hour mode, (hour12) → void

            // --- Halt and restart ---
            // While halted (CH = 1) the time stands still and the backup current drops.
            rtc.halt();                                                                      // Stop the oscillator, () → void
            var before = rtc.getTime();
            Thread.sleep(2000);
            System.out.println("halted for 2 s: " + before + " -> " + rtc.getTime());
            rtc.start();                                                                     // Start the oscillator, () → void

            // --- Correct the time and date separately ---
            var now = rtc.getTime();
            rtc.setTime(now.hour(), now.minute(), 0);                                        // Set the time, (hour, minute, second) → void
            rtc.setDate(2026, 11, 29, 7);                                                    // Set the date, (year, month, day, weekday) → void
            System.out.println("date: " + rtc.getDate());                                    // Read the date, () → Date

            // --- SQW/OUT ---
            // Connect an LED (with resistor) or a scope to SQW/OUT with a pull-up. At 1 Hz the
            // LED blinks; the clock registers update on its falling edge.
            rtc.setSquareWave(1);                                                            // Enable square wave, (frequencyHz 1|4096|8192|32768|null) → void
            System.out.printf("1 Hz square wave for 5 s, CONTROL=0x%02X%n", rtc.getControl()); // Read CONTROL, () → int
            Thread.sleep(5000);
            rtc.setOutput(false);                                                            // Drive SQW/OUT as a level, (level) → void
            System.out.println("static low for 2 s");
            Thread.sleep(2000);
            rtc.setOutput(true);
            System.out.printf("static high (released), CONTROL=0x%02X%n", rtc.getControl());

            // --- Battery-backed RAM ---
            // 56 bytes survive a power loss as long as the backup cell is fitted.
            rtc.writeRam(0, "hello DS1307".getBytes());                                      // Write battery-backed RAM, (address 0–55, data) → void
            System.out.println("RAM: " + new String(rtc.readRam(0, 12)));                    // Read battery-backed RAM, (address 0–55, length) → byte[]

            // --- Power cycle (only with a backup cell) ---
            // Manual step: remove the 5 V supply for a few seconds while the 3 V cell on VBAT
            // stays connected, then restore it. Time keeps running and the RAM keeps the message.
            if (battery) {
                System.out.println("remove VCC briefly now, then restore it ...");
                Thread.sleep(15000);
                show(rtc);
                System.out.println("RAM after power cycle: " + new String(rtc.readRam(0, 12)));
            }
        }
    }
}
