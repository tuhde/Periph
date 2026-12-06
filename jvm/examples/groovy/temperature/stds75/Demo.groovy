///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-groovy:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.temperature.STDS75Full

// Resolution sweep (9-12 bit, one reading per conversion time), then thermal watchdog: TOS 30 °C, THYS 28 °C, fault tolerance 2 and the OS output in interrupt mode; prints the temperature and the alert state once per second while the sensor is warmed with a finger. Then shows shutdown/wake and restores the defaults (TOS 80 °C, THYS 75 °C).

def bus = System.getenv("I2C_BUS") ? Integer.parseInt(System.getenv("I2C_BUS")) : 1

def connection = new I2CConnection(bus, STDS75Full.DEFAULT_ADDRESS)                                    // open I²C bus, device address, (bus, address=0x48) → I2CConnection
try {
    def sensor = new STDS75Full(connection)                                                            // construct driver, reads CONF once, (connection) → STDS75Full

    // --- Power-on configuration ---
    println String.format("config 0x%02X", sensor.readConfig())                                       // Read CONF, () → int
    println String.format("TOS %.1f °C, THYS %.1f °C", sensor.getTos(), sensor.getThys())             // Read TOS, () → double °C; Read THYS, () → double °C

    // --- One reading per conversion time at 9, 10, 11 and 12 bit ---
    for (int bits = 9; bits <= 12; bits++) {
        sensor.setResolution(bits)                                                                    // Set resolution, (bits) → void
        double wait = sensor.conversionTime()                                                         // Read conversion time, () → double s
        long start = System.nanoTime()
        Thread.sleep((long) (wait * 1000))
        double t = sensor.readTemperature()                                                           // Read temperature, () → double °C
        println String.format("%d bit  %.4f °C  after %.2f s", sensor.getResolution(), t, (System.nanoTime() - start) / 1e9d) // Read resolution, () → int
    }
    println "raw ${sensor.readRaw()}"                                                                 // Read raw value, () → int
    sensor.setResolution(9)                                                                           // Set resolution, (bits) → void
    // --- Thermal watchdog: TOS 30 °C, THYS 28 °C, fault tolerance 2, interrupt mode ---
    sensor.setTos(30.0)                                                                               // Set TOS, (celsius) → void
    sensor.setThys(28.0)                                                                             // Set THYS, (celsius) → void
    sensor.setFaultTolerance(2)                                                                           // Set fault tolerance, (count) → void
    sensor.setThermostatMode(true)                                                                            // Set thermostat mode, (interrupt) → void
    printf("TOS %.1f °C, THYS %.1f °C%n", sensor.getTos(), sensor.getThys())                        // Read TOS, () → double °C; Read THYS, () → double °C
    printf("warm the sensor with a finger ...%n")
    30.times {
        def t = sensor.readTemperature()                                                              // Read temperature, () → double °C
        def os = sensor.pollInterrupt()                                                               // Poll the alert model, () → boolean
        printf("%.3f °C  OS %s%n", t, os ? "ACTIVE" : "inactive")
        Thread.sleep(1000)
    }

    // --- Shutdown and wake ---
    sensor.shutdown()                                                                                 // Shut down, () → void
    printf("shutdown %b%n", sensor.isShutdown())                                                      // Read shutdown state, () → boolean
    Thread.sleep(2000)
    printf("frozen %.3f °C%n", sensor.readTemperature())                                              // Read temperature, () → double °C
    sensor.wake()                                                                                     // Wake, () → void
    Thread.sleep(200)
    printf("awake %.3f °C%n", sensor.readTemperature())                                               // Read temperature, () → double °C

    // --- Restore the power-on defaults ---
    sensor.writeConfig(0x00)                                                                          // Write CONF, (value) → void
    sensor.setTos(80.0)                                                                               // Set TOS, (celsius) → void
    sensor.setThys(75.0)                                                                             // Set THYS, (celsius) → void
} finally {
    connection.close()
}
