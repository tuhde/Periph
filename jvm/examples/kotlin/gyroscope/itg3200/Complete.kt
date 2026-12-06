///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.gyroscope.ITG3200Full

/**
 * Exercises every method in the ITG3200 public API; the defaults are restored at the end.
 */
fun main() {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, ITG3200Full.DEFAULT_ADDRESS).use { connection -> // open I²C bus, device address, (bus, address=0x68) → I2CConnection
        val s = ITG3200Full(connection) // construct driver, writes the defaults, (connection) → ITG3200Full

        println("WHO_AM_I 0x%02X".format(s.whoAmI()))                                                        // Read WHO_AM_I, () → int; 0x68 at AD0 = 0
        println(s.readGyro().toList())                                                                       // Read angular rates, () → double[] {x, y, z} °/s; 14.375 LSB per °/s minus the offset
        println(s.readRaw().toList())                                                                        // Read raw counts, () → int[] {x, y, z}
        println("temperature %.1f °C".format(s.readTemperature()))                                           // Read temperature, () → double °C; 35 + (raw + 13200) / 280
        println(s.readAll().toList())                                                                        // Read all, () → double[] {°C, x, y, z}; one 8-byte burst
        s.setSampleRate(100.0)                                                                               // Set sample rate, (hz) → void; SMPLRT_DIV, IllegalArgumentException if unreachable
        println(s.getSampleRate())                                                                           // Read sample rate, () → double Hz
        s.setDlpf(42)                                                                                        // Set low-pass bandwidth, (bandwidthHz) → void; 256/188/98/42/20/10/5, keeps the output rate
        s.setClockSource(1)                                                                                  // Set clock source, (source) → void; 0 internal, 1-3 PLL X/Y/Z, 4/5 external
        s.setStandby(false, false, true)                                                                     // Set axis standby, (x, y, z) → void
        s.setStandby(false, false, false)
        s.sleep()                                                                                            // Enter sleep mode, () → void
        s.wake()                                                                                             // Leave sleep mode, () → void
        println(s.calibrate(100).toList())                                                                   // Calibrate, (samples) → double[] {x, y, z} °/s; keep the sensor still
        s.setOffset(0.0, 0.0, 0.0)                                                                           // Set offset, (x, y, z) → void
        println(s.getOffset().toList())                                                                      // Read offset, () → double[] {x, y, z} °/s
        s.configureInterrupt(false, false, true, true)                                                       // Configure INT pin, (activeLow, openDrain, latch, anyReadClear) → void
        s.enableInterrupt(ITG3200Full.SOURCE_DATA_READY)                                                     // Enable source, (source) → void
        println(s.pollInterrupt())                                                                           // Read INT_STATUS, () → int; SOURCE_* mask, clears the flags
        s.disableInterrupt(ITG3200Full.SOURCE_DATA_READY)                                                    // Disable source, (source) → void
        s.onInterrupt({ println("data ready $it") })                                                         // Subscribe, (callback[, intPin]) → void; callback(status), polls without an INT pin
        Thread.sleep(1000)
        s.offInterrupt()                                                                                     // Unsubscribe, () → void
        s.reset()                                                                                            // Reset, () → void; waits 50 ms and re-applies the defaults
    }
}
