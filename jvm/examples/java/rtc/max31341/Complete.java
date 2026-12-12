///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0
import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.rtc.Max31341Full;

public class Complete {
    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, Max31341Full.DEFAULT_ADDRESS)) {         // open I²C bus, fixed device address, (bus, address) → I2CConnection
            var rtc = new Max31341Full(connection);                                           // Create MAX31341 Full driver, (connection) → Max31341Full
                                                                                             // checks REVID, leaves reset and starts the oscillator if needed

            rtc.setDatetime(2027, 1, 1, 5, 12, 0, 0);                                        // Write date/time, (year, month, day, weekday, hour, minute, second) → void
                                                                                             // one burst, then Set_RTC pulse (10 ms); runs one second later
            var dt = rtc.getDatetime();                                                      // Read date/time, () → DateTime
            int rev = rtc.revision();                                                        // Read REVID, () → int

            boolean stopped = rtc.oscillatorStopped();                                       // Read and consume OSF, () → boolean
                                                                                             // Int_status_reg clears on read; other flags are kept
            rtc.stopOscillator();                                                            // OSCONZ = 1, () → void
            rtc.startOscillator();                                                           // OSCONZ = 0, () → void
            rtc.softReset();                                                                 // SWRSTN 0 → 1, () → void

            rtc.setAlarm(1, new Max31341Full.Alarm(30, 0, 12, null, null));                  // Program alarm, (index, Alarm(second, minute, hour, day, date)) → void
                                                                                             // null fields are masked; also sets A1IE/A2IE
            rtc.setAlarm(2, new Max31341Full.Alarm(null, 0, 7, 1, null));                    // Alarm 2 has no seconds; day = weekday match, date = day of month
            var alarm1 = rtc.getAlarm(1);                                                    // Decode alarm, (index) → Alarm
            boolean flag = rtc.alarmFlag(1);                                                 // Read and consume A1F/A2F, (index) → boolean
            rtc.disableAlarm(2);                                                             // A2IE = 0, (index) → void
            int flags = rtc.clearFlags();                                                    // Read all flags and drop them, () → int

            rtc.setTimer(32, 16, true);                                                      // Countdown, (count 1..255, frequencyHz 1024/256/64/16, repeat) → void
                                                                                             // TIF every 32 / 16 Hz = 2 s
            rtc.pauseTimer();                                                                // TPAUSE = 1, () → void
            int count = rtc.readTimer();                                                     // Read Timer_Count, () → int
            rtc.resumeTimer();                                                               // TPAUSE = 0, () → void
            rtc.stopTimer();                                                                 // TE = 0, () → void

            rtc.setSquareWave(1);                                                            // Square wave on INTB/CLKOUT, (frequencyHz 1/4096/8192/32768/null) → void
                                                                                             // null = INTCN 1 (INTB carries interrupts)
            rtc.setExternalClock(null);                                                      // Sync input on INTA/CLKIN, (frequencyHz 1/50/60/32768/null) → void
                                                                                             // null = internal oscillator

            rtc.setComparator(2.0, false);                                                   // AIN comparator, (thresholdV 1.3/1.7/2.0/2.2, rising) → void
            rtc.setPowerManagement(null);                                                    // AIN = backup supply, (manualBackup null/true/false) → void
                                                                                             // null = automatic switch-over; analog flag = power fail
            rtc.setTrickleCharger(null, false);                                              // Trickle charger, (resistorKohm 3/6/11/null, diode) → void
                                                                                             // null = off; only enable with a rechargeable cell on AIN
            rtc.setDigitalInterruptPolarity(true);                                           // D1 edge, (rising) → void
            rtc.setTimeout(true);                                                            // I²C bus timeout, (enabled) → void

            rtc.enterDataRetention();                                                        // DATA_RETEN = 1, OSCONZ = 1, () → void
                                                                                             // 5 nA; clock stops, RAM and registers are kept
            rtc.exitDataRetention();                                                         // DATA_RETEN = 0, OSCONZ = 0, () → void

            rtc.writeRam(0, "Periph".getBytes());                                            // Write RAM, (address 0..63, data) → void
            byte[] ram = rtc.readRam(0, 6);                                                  // Read RAM, (address, length) → byte[]

            rtc.onInterrupt(status -> System.out.printf("interrupt status 0x%02X%n", status)); // Subscribe, (callback) → void
                                                                                             // intPin edge if wired, else a 5 ms polling thread
            rtc.enableInterrupt(Max31341Full.SOURCE_ALARM1 | Max31341Full.SOURCE_TIMER);     // Int_en bits + INTCN = 1, (source) → void
            int status = rtc.pollInterrupt();                                                // Read and clear flags, () → int
            rtc.disableInterrupt(Max31341Full.SOURCE_ALARM1 | Max31341Full.SOURCE_TIMER);    // Clear Int_en bits, (source) → void
            rtc.offInterrupt();                                                              // Unsubscribe, () → void

            System.out.printf("%s revision %d osf %b alarm1 %s flag %b flags 0x%02X%n", dt, rev, stopped, alarm1, flag, flags);
            System.out.printf("timer %d ram %s status 0x%02X%n", count, new String(ram), status);
        }
    }
}
