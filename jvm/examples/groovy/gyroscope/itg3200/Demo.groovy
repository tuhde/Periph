///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-groovy:1.6.1

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.gyroscope.ITG3200Full

def bus = System.getenv("I2C_BUS") ? Integer.parseInt(System.getenv("I2C_BUS")) : 1

def connection = new I2CConnection(bus, ITG3200Full.DEFAULT_ADDRESS) // open I²C bus, device address, (bus, address=0x68) → I2CConnection
try {
    def s = new ITG3200Full(connection) // construct driver, writes the defaults, (connection) → ITG3200Full

    printf("WHO_AM_I 0x%02X%n", s.whoAmI())                                                              // Read WHO_AM_I, () → int
    println("Keep the board still: calibrating...")
    Thread.sleep(500)
    println(s.calibrate(100).toList())                                                                   // Calibrate, (samples) → double[] {x, y, z} °/s
    s.setSampleRate(100)                                                                                 // Set sample rate, (hz) → void
    println("Rotate the board about Z for 10 s")
    double heading = 0                                                                                   // Read angular rates, () → double[] {x, y, z} °/s
    1000.times {
        heading += s.readGyro()[2] * 0.01d
        Thread.sleep(10)
    }
    printf("heading change %.1f °%n", heading)
    for (int bw : [256, 42, 5]) {                                                                        // Set low-pass bandwidth, (bandwidthHz) → void
        s.setDlpf(bw)
        Thread.sleep(50)
        double[] z = new double[100]
        double mean = 0
        for (int i = 0; i < 100; i++) { z[i] = s.readGyro()[2]; mean += z[i] / 100; Thread.sleep(10) }
        double variance = 0
        for (double v : z) variance += (v - mean) * (v - mean) / 100
        printf("%d Hz low-pass: noise %.3f °/s%n", bw, Math.sqrt(variance))
    }
    printf("temperature %.1f °C%n", s.readTemperature())                                                 // Read temperature, () → double °C
    s.configureInterrupt(false, false, true, true)                                                       // Configure INT pin, (activeLow, openDrain, latch, anyReadClear) → void
    s.enableInterrupt(ITG3200Full.SOURCE_DATA_READY)                                                     // Enable source, (source) → void
    s.onInterrupt({ int status -> } as java.util.function.IntConsumer)                                   // Subscribe, (callback[, intPin]) → void
    Thread.sleep(1000)
    s.offInterrupt()                                                                                     // Unsubscribe, () → void
    s.disableInterrupt(ITG3200Full.SOURCE_DATA_READY)                                                    // Disable source, (source) → void
    s.sleep()                                                                                            // Enter sleep mode, () → void
    Thread.sleep(500)
    s.wake()                                                                                             // Leave sleep mode, () → void
    s.setStandby(true, false, false)                                                                     // Set axis standby, (x, y, z) → void
    Thread.sleep(500)
    s.setStandby(false, false, false)
    println(s.readRaw().toList())                                                                        // Read raw counts, () → int[] {x, y, z}
    s.reset()                                                                                            // Reset, () → void
} finally {
    connection.close()
}
