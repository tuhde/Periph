///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-groovy:1.6.1

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.temperature.STDS75Full
import java.util.function.DoubleConsumer

// Exercises every method in the STDS75 public API; the power-on defaults are restored at the end.

def bus = System.getenv("I2C_BUS") ? Integer.parseInt(System.getenv("I2C_BUS")) : 1

def connection = new I2CConnection(bus, STDS75Full.DEFAULT_ADDRESS)                                    // open I²C bus, device address, (bus, address=0x48) → I2CConnection
try {
    def sensor = new STDS75Full(connection)                                                            // construct driver, reads CONF once, (connection) → STDS75Full

    def t = sensor.readTemperature()                                                                  // Read temperature, () → double °C
                                                                                                      // decodes TEMP, two's-complement word / 256
    printf("temperature %.3f °C%n", t)
    printf("raw %d%n", sensor.readRaw())                                                              // Read raw count, () → int
                                                                                                      // signed 16-bit value, raw / 256 = °C
    printf("config 0x%02X%n", sensor.readConfig())                                                    // Read CONF, () → int
                                                                                                      // reset value 0x00; refreshes the shadow copy
    sensor.writeConfig(0x00)                                                                          // Write CONF, (value) → void
                                                                                                      // bit 7 is forced to 0

    sensor.setTos(30.0)                                                                               // Set TOS, (celsius) → void
                                                                                                      // rounded to 0.0625 °C, clamped to -55..+125 °C
    sensor.setThys(28.0)                                                                             // Set THYS, (celsius) → void
                                                                                                      // same 9-bit coding as TOS
    printf("TOS %.1f °C%n", sensor.getTos())                                                          // Read TOS, () → double °C
                                                                                                      // 12 bits, 0.0625 °C per LSB
    printf("THYS %.1f °C%n", sensor.getThys())                                                      // Read THYS, () → double °C
                                                                                                      // 12 bits, 0.0625 °C per LSB

    sensor.setResolution(12)                                                                          // Set resolution, (bits) → void
                                                                                                      // RC1:RC0, 9..12 bits (LSB 0.5 .. 0.0625 °C)
    println "resolution ${sensor.getResolution()}"                                                    // Read resolution, () → int
    println "conversion time ${sensor.conversionTime()} s"                                            // Read conversion time, () → double s
                                                                                                      // 0.15 / 0.3 / 0.6 / 1.2 s for 9 / 10 / 11 / 12 bit
    sensor.setResolution(9)                                                                           // Set resolution, (bits) → void

    sensor.setFaultTolerance(2)                                                                           // Set fault tolerance, (count 1|2|4|6) → void
                                                                                                      // consecutive conversions before OS activates
    sensor.setPolarity(false)                                                                       // Set OS/INT polarity, (activeHigh) → void
                                                                                                      // POL bit, false = active low
    sensor.setThermostatMode(true)                                                                            // Set thermostat mode, (interrupt) → void
                                                                                                      // M bit, true = interrupt mode

    sensor.shutdown()                                                                                 // Shut down, () → void
                                                                                                      // SD bit, TEMP keeps its last value
    printf("shutdown %b%n", sensor.isShutdown())                                                      // Read shutdown state, () → boolean
                                                                                                      // CONF bit 0
    sensor.wake()                                                                                     // Wake, () → void
                                                                                                      // first result after one conversion time
    Thread.sleep(200)

    sensor.onInterrupt({ double c -> printf("OS at %.3f °C%n", c) } as DoubleConsumer)                // Subscribe to OS, (callback) → void
                                                                                                      // OS pin edges, or a 1 s polling thread without a pin
    printf("OS active %b%n", sensor.pollInterrupt())                                                  // Poll the alert model, () → boolean
                                                                                                      // reads TEMP (resets an interrupt-mode OS), TOS, THYS
    Thread.sleep(3000)
    sensor.offInterrupt()                                                                             // Unsubscribe, () → void

    sensor.writeConfig(0x00)                                                                          // Write CONF, (value) → void
                                                                                                      // back to the power-on default
    sensor.setTos(80.0)                                                                               // Set TOS, (celsius) → void
    sensor.setThys(75.0)                                                                             // Set THYS, (celsius) → void
} finally {
    connection.close()
}
