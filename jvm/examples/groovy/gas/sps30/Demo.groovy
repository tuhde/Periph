///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-groovy:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.gas.Sps30Full

import java.util.HexFormat

/** Maps PM2.5 (µg/m³) to a simple air-quality band. */
static String band(double pm25) {
    if (pm25 < 12) return "good"
    if (pm25 < 35) return "moderate"
    if (pm25 < 55) return "unhealthy for sensitive groups"
    "unhealthy"
}

def bus  = System.getenv().getOrDefault("I2C_BUS", "1") as int
def addr = Integer.parseInt(System.getenv().getOrDefault("I2C_ADDR", "0x69").replaceFirst("^0[xX]", ""), 16)

def connection = new I2CConnection(bus, addr)
try {
    def sensor = new Sps30Full(connection)                                                          // Create SPS30 driver, (connection) → Sps30Full

    // --- Identity and configuration ---
    // The article code doubles as the presence check; the cleaning interval is
    // stored in the module (default 7 days).
    sensor.init()                                                                                   // Read article code, start measurement, () → void
    println "article code  ${sensor.articleCode()}"                                                 // Article code, () → String
    println "serial number ${sensor.serialNumber()}"                                                // Serial number, () → String
    println "cleaning every ${sensor.getCleaningInterval()} s"                                      // Auto-cleaning interval, () → long s

    // --- Dust monitor: 30 s of samples ---
    // init() started the measurement; the fan needs < 8 s before the values are
    // valid. One sample per second, printed every 2 s.
    sensor.start()                                                                                  // Start measurement, () → void
    long start = System.currentTimeMillis()
    while (System.currentTimeMillis() - start < 30_000) {
        def v = sensor.readAll()                                                                    // All ten values, () → Measurement µg/m³, 1/cm³, µm
        def m = v.mass()
        System.out.printf("PM1.0 %5.1f  PM2.5 %5.1f  PM4.0 %5.1f  PM10 %5.1f ug/m3  size %.2f um  -> %s%n",
                m.pm1_0(), m.pm2_5(), m.pm4_0(), m.pm10(), v.typicalSizeUm(), band(m.pm2_5()))
        Thread.sleep(1000)
        println "mass only: ${sensor.read()}"                                                       // Mass concentrations, () → Mass µg/m³
    }

    // --- Particle counts ---
    // The number-concentration bins are cumulative: nc2_5 counts every particle
    // from 0.3 µm to 2.5 µm, so the values never decrease from left to right.
    def n = sensor.readNumberConcentration()                                                        // Number concentrations, () → NumberConcentration 1/cm³
    System.out.printf("per cm3: <0.5 %.1f  <1.0 %.1f  <2.5 %.1f  <4.0 %.1f  <10 %.1f%n",
            n.nc0_5(), n.nc1_0(), n.nc2_5(), n.nc4_0(), n.nc10())

    // --- Manual fan cleaning ---
    // The fan runs at full speed for 10 s and the values are not updated; the
    // driver blocks for that time, so no output is printed meanwhile.
    println "fan cleaning (10 s) ..."
    sensor.startFanCleaning()                                                                       // Manual fan cleaning, () → void
    while (!sensor.dataReady()) {                                                                   // Data-ready flag, () → boolean
        Thread.sleep(200)
    }
    println "after cleaning: ${sensor.read()}"                                                      // Mass concentrations, () → Mass µg/m³

    // --- Auto-cleaning interval ---
    // PERMANENT WRITE: the interval lives in non-volatile memory, so it is set
    // to 4 days and restored right away. A read returns the old value until the
    // next start or reset.
    long old = sensor.getCleaningInterval()                                                         // Auto-cleaning interval, () → long s
    sensor.setCleaningInterval(4L * 24 * 3600)                                                      // Set auto-cleaning interval, (seconds) → void
    sensor.setCleaningInterval(old)                                                                 // Set auto-cleaning interval, (seconds) → void
    println "cleaning interval restored to ${old} s"

    // --- Raw pointer access ---
    // readWord / writeCommand handle the CRCs; here the data-ready flag and a
    // Stop Measurement command.
    println "raw data-ready word: ${HexFormat.of().formatHex(sensor.readWord(0x0202))}"             // Raw read, (pointer) → byte[2]
    sensor.writeCommand(0x0104)                                                                     // Raw write, (pointer, data...) → void

    // --- Idle mode and reset ---
    // Stopped, the module draws < 8 mA and the fan rests; the data-ready flag
    // stays clear. reset() returns to the power-on state (Idle mode).
    sensor.stop()                                                                                   // Stop measurement, () → void
    Thread.sleep(2000)
    println "data ready while idle: ${sensor.dataReady()}"                                          // Data-ready flag, () → boolean
    sensor.reset()                                                                                  // Software reset, () → void
    println "reset done, module idle"
} finally {
    connection.close()
}
