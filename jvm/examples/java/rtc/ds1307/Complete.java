///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-java:1.6.1

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.rtc.Ds1307Full;

public class Complete {
    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, Ds1307Full.DEFAULT_ADDRESS)) {          // open I²C bus, fixed device address, (bus, address) → I2CConnection
            var rtc = new Ds1307Full(connection);                                            // Create DS1307 Full driver, (connection) → Ds1307Full
                                                                                             // reads SECONDS once, no writes

            rtc.setDatetime(2026, 11, 29, 7, 14, 30, 0);                                     // Set calendar clock, (year 2000–2099, month, day, weekday 1=Mon…7=Sun, hour, minute, second) → void
                                                                                             // one 7-byte write; CH = 0 starts the oscillator, 24-hour mode
            var dt = rtc.getDatetime();                                                      // Read calendar clock, () → DateTime
                                                                                             // one burst read of 0x00–0x06; hour is always 0–23
            boolean running = rtc.isRunning();                                               // Query oscillator, () → boolean
                                                                                             // true when SECONDS.CH = 0
            boolean valid = rtc.valid();                                                     // Query time validity, () → boolean
                                                                                             // false after a first power-up or a lost backup cell
            rtc.halt();                                                                      // Stop the oscillator, () → void
                                                                                             // CH = 1: minimises the backup current
            rtc.start();                                                                     // Start the oscillator, () → void
                                                                                             // CH = 0, the seconds value is kept

            rtc.setTime(9, 5, 0);                                                            // Set the time, (hour 0–23, minute, second) → void
                                                                                             // keeps CH and the current 12/24-hour mode
            var time = rtc.getTime();                                                        // Read the time, () → Time
            rtc.setDate(2026, 11, 30, 1);                                                    // Set the date, (year, month, day, weekday 1=Mon…7=Sun) → void
            var date = rtc.getDate();                                                        // Read the date, () → Date

            rtc.setHourMode(true);                                                           // Select 12/24-hour mode, (hour12) → void
                                                                                             // re-enters the current hour in the new format
            rtc.setHourMode(false);                                                          // Back to 24-hour mode, (hour12) → void

            rtc.setSquareWave(1);                                                            // Enable square wave, (frequencyHz 1|4096|8192|32768|null) → void
                                                                                             // SQWE = 1; open-drain SQW/OUT needs a pull-up
            rtc.setSquareWave(null);                                                         // Disable square wave, (null) → void
                                                                                             // SQWE = 0, the pin follows OUT
            rtc.setOutput(true);                                                             // Drive SQW/OUT as a level, (level) → void
                                                                                             // SQWE = 0, OUT = 1: open drain released
            int control = rtc.getControl();                                                  // Read CONTROL, () → int
                                                                                             // OUT bit 7, SQWE bit 4, RS bits 1:0

            rtc.writeRam(0, "Periph".getBytes());                                            // Write battery-backed RAM, (address 0–55, data) → void
                                                                                             // starts at register 0x08 + address, no wrap past 55
            byte[] data = rtc.readRam(0, 6);                                                 // Read battery-backed RAM, (address 0–55, length) → byte[]

            System.out.println(dt + " running=" + running + " valid=" + valid);
            System.out.println(time + " " + date);
            System.out.printf("CONTROL=0x%02X RAM=%s%n", control, new String(data));
        }
    }
}
