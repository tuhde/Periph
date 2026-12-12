///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-groovy:1.7.0

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.light.Veml7700Full
import it.uhde.periph.chips.light.Veml7700Minimal

/*
 * Demo: daylight logger. Prints the ID, then once per second for 30 s the auto-ranged lux and
 * the WHITE count with the selected gain and integration time; sets a threshold window around
 * the current value with persistence 4 and prints the threshold flags while you cover and
 * uncover the sensor; finally shows the slow refresh of power-saving mode 4 and shuts down.
 */

def bus = System.getenv("I2C_BUS") ? Integer.parseInt(System.getenv("I2C_BUS")) : 1

def connection = new I2CConnection(bus, Veml7700Minimal.DEFAULT_ADDRESS)                   // open I²C bus, device address, (bus, address=0x10) → I2CConnection
try {
    def sensor = new Veml7700Full(connection)                                             // construct driver, (connection) → Veml7700Full
    System.out.printf("ID 0x%04X%n", sensor.readId())                                     // Read the ID register, () → int

    // --- Daylight logger ---
    // autoRange() picks the gain and integration time that keep the count in
    // 1000–30000, so the same code works from a dark room to direct sunlight.
    for (int i = 0; i < 30; i++) {
        def lux = sensor.autoRange()                                                   // Auto range, () → double lx
        def white = sensor.readWhite()                                                    // Read WHITE count, () → int
        System.out.printf("%10.2f lx  white %5d  gain x%s  %d ms%n", lux, white,
                sensor.getGain(), sensor.getIntegrationTime())                            // Gain, Integration time, () → double, int
        Thread.sleep(1000)
    }

    // --- Threshold window ---
    // The VEML7700 has no interrupt pin: crossing the window sets flags in ALS_INT,
    // which the driver polls. Persistence 4 ignores brief flickers.
    def raw = sensor.readRaw()                                                            // Read ALS count, () → int
    sensor.setThresholds(raw.intdiv(2), Math.min(65535, raw * 2))                               // Threshold window, (low, high) → void
    sensor.setPersistence(4)                                                              // Persistence, (count) → void
    sensor.enableThresholdFlags(true)                                                     // Threshold flags, (enable) → void
    def window = sensor.getThresholds()                                                   // Threshold window, () → Thresholds
    System.out.printf("window %d..%d counts: cover and uncover the sensor%n", window.low(), window.high())
    for (int i = 0; i < 20; i++) {
        def flags = sensor.readInterruptFlags()                                           // Threshold flags, () → int
        def state = (flags & Veml7700Full.FLAG_LOW) != 0 ? "below"
                : (flags & Veml7700Full.FLAG_HIGH) != 0 ? "above" : "inside"
        System.out.printf("count %5d  flags 0x%04X  %s%n", sensor.readRaw(), flags, state)
        Thread.sleep(500)
    }
    sensor.enableThresholdFlags(false)

    // --- Power saving ---
    // Mode 4 refreshes the result only every few seconds and draws a few µA.
    sensor.setPowerSaving(4)                                                              // Power saving, (mode) → void
    System.out.println("power-saving mode 4: the value updates every few seconds")
    for (int i = 0; i < 10; i++) {
        System.out.printf("%.2f lx%n", sensor.readLux())                                  // Read illuminance, () → double lx
        Thread.sleep(1000)
    }
    sensor.setPowerSaving(4, false)

    // --- Shutdown ---
    // In shutdown the sensor draws 0.5 µA and keeps the last value readable.
    sensor.shutdown()                                                                     // Shut down, () → void
    System.out.printf("shut down, last value %.2f lx%n", sensor.readLux())
} finally {
    connection.close()
}
