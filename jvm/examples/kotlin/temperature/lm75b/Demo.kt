///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.temperature.LM75BFull

// Thermal watchdog: Tos 30 °C, Thyst 28 °C, fault queue 2 and the OS output in interrupt mode; prints the temperature and the OS state once per second while the sensor is warmed with a finger. Then shows shutdown/wake and restores the defaults (Tos 80 °C, Thyst 75 °C).

fun main() {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, LM75BFull.DEFAULT_ADDRESS).use { connection ->                                 // open I²C bus, device address, (bus, address=0x48) → I2CConnection
        val sensor = LM75BFull(connection)                                                            // construct driver, reads Conf once, (connection) → LM75BFull

        // --- Thermal watchdog: Tos 30 °C, Thyst 28 °C, fault queue 2, interrupt mode ---
        sensor.setTos(30.0)                                                                           // Set Tos, (celsius) → void
        sensor.setThyst(28.0)                                                                         // Set Thyst, (celsius) → void
        sensor.setFaultQueue(2)                                                                       // Set fault queue, (count) → void
        sensor.setOsMode(true)                                                                        // Set OS mode, (interrupt) → void
        println("Tos %.1f °C, Thyst %.1f °C".format(sensor.getTos(), sensor.getThyst()))              // Read Tos, () → double °C; Read Thyst, () → double °C
        println("warm the sensor with a finger ...")
        repeat(30) {
            val t = sensor.readTemperature()                                                          // Read temperature, () → double °C
            val os = sensor.pollInterrupt()                                                           // Poll the OS model, () → boolean
            println("%.3f °C  OS %s".format(t, if (os) "ACTIVE" else "inactive"))
            Thread.sleep(1000)
        }

        // --- Shutdown and wake ---
        sensor.shutdown()                                                                             // Shut down, () → void
        println("shutdown %b".format(sensor.isShutdown()))                                            // Read shutdown state, () → boolean
        Thread.sleep(2000)
        println("frozen %.3f °C".format(sensor.readTemperature()))                                    // Read temperature, () → double °C
        sensor.wake()                                                                                 // Wake, () → void
        Thread.sleep(100)
        println("awake %.3f °C".format(sensor.readTemperature()))                                     // Read temperature, () → double °C

        // --- Restore the power-on defaults ---
        sensor.writeConfig(0x00)                                                                      // Write Conf, (value) → void
        sensor.setTos(80.0)                                                                           // Set Tos, (celsius) → void
        sensor.setThyst(75.0)                                                                         // Set Thyst, (celsius) → void
    }
}
