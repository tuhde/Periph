///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-groovy:1.6.1

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.temperature.LM75BFull
import java.util.function.DoubleConsumer

// Exercises every method in the LM75B public API; the power-on defaults are restored at the end.

def bus = System.getenv("I2C_BUS") ? Integer.parseInt(System.getenv("I2C_BUS")) : 1

def connection = new I2CConnection(bus, LM75BFull.DEFAULT_ADDRESS)                                    // open I²C bus, device address, (bus, address=0x48) → I2CConnection
try {
    def sensor = new LM75BFull(connection)                                                            // construct driver, reads Conf once, (connection) → LM75BFull

    def t = sensor.readTemperature()                                                                  // Read temperature, () → double °C
                                                                                                      // decodes Temp, 11 bits, 0.125 °C two's complement
    printf("temperature %.3f °C%n", t)
    printf("raw %d%n", sensor.readRaw())                                                              // Read raw count, () → int
                                                                                                      // signed 11-bit count, 0.125 °C per LSB
    printf("config 0x%02X%n", sensor.readConfig())                                                    // Read Conf, () → int
                                                                                                      // reset value 0x00; refreshes the shadow copy
    sensor.writeConfig(0x00)                                                                          // Write Conf, (value) → void
                                                                                                      // bits 7:5 are forced to 0

    sensor.setTos(30.0)                                                                               // Set Tos, (celsius) → void
                                                                                                      // rounded to 0.5 °C, clamped to -55..+125 °C
    sensor.setThyst(28.0)                                                                             // Set Thyst, (celsius) → void
                                                                                                      // same 9-bit coding as Tos
    printf("Tos %.1f °C%n", sensor.getTos())                                                          // Read Tos, () → double °C
                                                                                                      // 9 bits, 0.5 °C per LSB
    printf("Thyst %.1f °C%n", sensor.getThyst())                                                      // Read Thyst, () → double °C
                                                                                                      // 9 bits, 0.5 °C per LSB

    sensor.setFaultQueue(2)                                                                           // Set fault queue, (count 1|2|4|6) → void
                                                                                                      // consecutive conversions before OS activates
    sensor.setOsPolarity(false)                                                                       // Set OS polarity, (activeHigh) → void
                                                                                                      // OS_POL bit, false = active low
    sensor.setOsMode(true)                                                                            // Set OS mode, (interrupt) → void
                                                                                                      // OS_COMP_INT bit, true = interrupt mode

    sensor.shutdown()                                                                                 // Shut down, () → void
                                                                                                      // SHUTDOWN bit, Temp keeps its last value
    printf("shutdown %b%n", sensor.isShutdown())                                                      // Read shutdown state, () → boolean
                                                                                                      // Conf bit 0
    sensor.wake()                                                                                     // Wake, () → void
                                                                                                      // next result after <= 100 ms
    Thread.sleep(100)

    sensor.onInterrupt({ double c -> printf("OS at %.3f °C%n", c) } as DoubleConsumer)                // Subscribe to OS, (callback) → void
                                                                                                      // OS pin edges, or a 1 s polling thread without a pin
    printf("OS active %b%n", sensor.pollInterrupt())                                                  // Poll the OS model, () → boolean
                                                                                                      // reads Temp (resets an interrupt-mode OS), Tos, Thyst
    Thread.sleep(3000)
    sensor.offInterrupt()                                                                             // Unsubscribe, () → void

    sensor.writeConfig(0x00)                                                                          // Write Conf, (value) → void
                                                                                                      // back to the power-on default
    sensor.setTos(80.0)                                                                               // Set Tos, (celsius) → void
    sensor.setThyst(75.0)                                                                             // Set Thyst, (celsius) → void
} finally {
    connection.close()
}
