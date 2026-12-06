///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.light.Vcnl4200Full
import it.uhde.periph.chips.light.Vcnl4200Minimal

fun main() {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, Vcnl4200Minimal.DEFAULT_ADDRESS).use { connection ->                        // open I²C bus, device address, (bus, address=0x51) → I2CConnection
        val sensor = Vcnl4200Full(connection)                                                      // construct driver, (connection) → Vcnl4200Full
        // checks ID 0x1058, ALS 50 ms on, PS 16 bit / duty 1/160 / 50 mA on

        println("id 0x%04X".format(sensor.deviceId()))                                             // Read the ID register, () → int
        // 0x1058 for the VCNL4200 (bits 11:8 = version code)
        println(sensor.readProximity())                                                            // Read proximity, () → int counts
        // PS_DATA; larger = closer
        println(sensor.readLux())                                                                  // Read ambient light, () → double lux
        // ALS_DATA × sensitivity of the current integration time
        println(sensor.readAls())                                                                  // Read raw ALS, () → int counts
        // ALS_DATA, 0–65535
        println(sensor.readWhite())                                                                // Read raw white channel, () → int counts
        // WHITE_DATA, 0–65535
        println(Vcnl4200Minimal.alsSensitivity(400))                                               // ALS resolution, (milliseconds) → double lx/count
        // 0.024, 0.012, 0.006, 0.003 lx/count
        println(Vcnl4200Minimal.alsMaxRange(400))                                                  // ALS range, (milliseconds) → double lx
        // 1573, 786, 393, 197 lx

        sensor.setAlsIntegrationTime(100)                                                          // ALS integration time, (milliseconds 50/100/200/400) → void
        // 100 ms = 0.012 lx/count, 786 lx range
        println(sensor.getAlsIntegrationTime())                                                    // ALS integration time, () → int ms
        // read back from ALS_CONF
        sensor.setAlsPersistence(2)                                                                // ALS persistence, (count 1/2/4/8) → void
        // consecutive results outside the window
        sensor.setAlsInterruptChannel(false)                                                       // ALS interrupt channel, (white) → void
        // false = ALS channel, true = white channel
        sensor.setAlsThresholds(1000, 20000)                                                       // ALS window, (low, high counts 0–65535) → void
        // counts = lux / sensitivity
        println(sensor.getAlsThresholds())                                                         // ALS window, () → int[] {low, high}
        // ALS_THDL, ALS_THDH
        sensor.alsDisable()                                                                        // ALS off, () → void
        // ALS_SD = 1
        sensor.alsEnable()                                                                         // ALS on, () → void
        // ALS_SD = 0; next result after one integration

        sensor.setPsResolution(16)                                                                 // PS resolution, (bits 12/16) → void
        // set before the thresholds
        sensor.setPsDuty(160)                                                                      // IRED duty, (ratio 160/320/640/1280) → void
        // on/off ratio 1/160
        sensor.setPsIntegrationTime(2.0)                                                           // PS integration time, (t 1/1.5/2/4/8/9) → void
        // in units of T
        sensor.setPsPersistence(2)                                                                 // PS persistence, (count 1–4) → void
        // consecutive hits for an interrupt
        sensor.setPsMultiPulse(2)                                                                  // Multi-pulse, (count 1/2/4/8) → void
        // IRED pulses per measurement
        sensor.setLedCurrent(100)                                                                  // IRED current, (milliamperes 50–200) → void
        // 50, 75, 100, 120, 140, 160, 180 or 200 mA
        sensor.setPsThresholds(1000, 3000)                                                         // PS window, (low away, high close) → void
        // 0–4095 at 12 bit
        println(sensor.getPsThresholds())                                                          // PS window, () → int[] {low, high}
        // PS_THDL, PS_THDH
        sensor.setPsCancellation(0)                                                                // Cancellation, (level 0–65535) → void
        // subtracted from every PS result
        sensor.setPsSunlight(true)                                                                 // Sunlight, (cancel[, doubleImmunity, capability1_5x, outputFF]) → void
        // PS_SC_EN; the flags set PS_SC_ADV, PS_SP and PS_SPO
        sensor.setPsSmartPersistence(true)                                                         // Smart persistence, (on) → void
        // faster response with persistence > 1
        sensor.psDisable()                                                                         // PS off, () → void
        // PS_SD = 1
        sensor.psEnable()                                                                          // PS on, () → void
        // PS_SD = 0

        sensor.setPsActiveForce(true)                                                              // Active-force mode, (on) → void
        // PS measures only on trigger
        println(sensor.triggerPs())                                                                // One PS measurement, () → int counts
        // writes PS_TRIG, waits 20 ms, reads PS_DATA
        sensor.setPsActiveForce(false)
        sensor.setPsLogicOutput(true)                                                              // Logic-output mode, (on) → void
        // INT low while close, high once away
        Thread.sleep(1000)
        sensor.setPsLogicOutput(false)

        println(sensor.status())                                                                   // Interrupt flags, () → int
        // INT_FLAG high byte; reading clears it
        sensor.enableInterrupt(Vcnl4200Minimal.SOURCE_ALS_HIGH or Vcnl4200Minimal.SOURCE_PS_CLOSE)  // Enable sources, (source) → void
        // ALS_INT_EN covers both ALS sources; IllegalStateException in logic-output mode
        println(sensor.pollInterrupt())                                                            // Pending flags, () → int
        // reads and clears INT_FLAG
        sensor.onInterrupt { f -> println("interrupt 0x%02X".format(f)) }                          // Subscribe, (callback(flags), intPin=null) → void
        // falling edge on INT, or poll every 100 ms
        Thread.sleep(10000)
        sensor.offInterrupt()                                                                      // Unsubscribe, () → void
        sensor.disableInterrupt(Vcnl4200Minimal.SOURCE_ALS_HIGH or Vcnl4200Minimal.SOURCE_ALS_LOW
                or Vcnl4200Minimal.SOURCE_PS_CLOSE or Vcnl4200Minimal.SOURCE_PS_AWAY)              // Disable sources, (source) → void
        // clears ALS_INT_EN and PS_INT
    }
}
