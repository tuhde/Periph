///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-kotlin:1.7.0

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.temperature.STDS75Full
import it.uhde.periph.chips.temperature.STDS75Minimal

// Resolution sweep (9-12 bit, one reading per conversion time), then thermal watchdog: TOS 30 °C, THYS 28 °C, fault tolerance 2 and the OS output in interrupt mode; prints the temperature and the alert state once per second while the sensor is warmed with a finger. Then shows shutdown/wake and restores the defaults (TOS 80 °C, THYS 75 °C).

fun main() {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, STDS75Minimal.DEFAULT_ADDRESS).use { connection ->                                 // open I²C bus, device address, (bus, address=0x48) → I2CConnection
        val sensor = STDS75Full(connection)                                                            // construct driver, reads CONF once, (connection) → STDS75Full

        // --- Power-on configuration ---
        println("config 0x%02X".format(sensor.readConfig()))                                          // Read CONF, () → int
        println("TOS %.1f °C, THYS %.1f °C".format(sensor.getTos(), sensor.getThys()))                // Read TOS, () → double °C; Read THYS, () → double °C

        // --- One reading per conversion time at 9, 10, 11 and 12 bit ---
        for (bits in 9..12) {
            sensor.setResolution(bits)                                                                // Set resolution, (bits) → void
            val wait = sensor.conversionTime()                                                        // Read conversion time, () → double s
            val start = System.nanoTime()
            Thread.sleep((wait * 1000).toLong())
            val t = sensor.readTemperature()                                                          // Read temperature, () → double °C
            println("%d bit  %.4f °C  after %.2f s".format(sensor.getResolution(), t, (System.nanoTime() - start) / 1e9)) // Read resolution, () → int
        }
        println("raw %d".format(sensor.readRaw()))                                                    // Read raw value, () → int
        sensor.setResolution(9)                                                                       // Set resolution, (bits) → void
        // --- Thermal watchdog: TOS 30 °C, THYS 28 °C, fault tolerance 2, interrupt mode ---
        sensor.setTos(30.0)                                                                           // Set TOS, (celsius) → void
        sensor.setThys(28.0)                                                                         // Set THYS, (celsius) → void
        sensor.setFaultTolerance(2)                                                                       // Set fault tolerance, (count) → void
        sensor.setThermostatMode(true)                                                                        // Set thermostat mode, (interrupt) → void
        println("TOS %.1f °C, THYS %.1f °C".format(sensor.getTos(), sensor.getThys()))              // Read TOS, () → double °C; Read THYS, () → double °C
        println("warm the sensor with a finger ...")
        repeat(30) {
            val t = sensor.readTemperature()                                                          // Read temperature, () → double °C
            val os = sensor.pollInterrupt()                                                           // Poll the alert model, () → boolean
            println("%.3f °C  OS %s".format(t, if (os) "ACTIVE" else "inactive"))
            Thread.sleep(1000)
        }

        // --- Shutdown and wake ---
        sensor.shutdown()                                                                             // Shut down, () → void
        println("shutdown %b".format(sensor.isShutdown()))                                            // Read shutdown state, () → boolean
        Thread.sleep(2000)
        println("frozen %.3f °C".format(sensor.readTemperature()))                                    // Read temperature, () → double °C
        sensor.wake()                                                                                 // Wake, () → void
        Thread.sleep(200)
        println("awake %.3f °C".format(sensor.readTemperature()))                                     // Read temperature, () → double °C

        // --- Restore the power-on defaults ---
        sensor.writeConfig(0x00)                                                                      // Write CONF, (value) → void
        sensor.setTos(80.0)                                                                           // Set TOS, (celsius) → void
        sensor.setThys(75.0)                                                                         // Set THYS, (celsius) → void
    }
}
