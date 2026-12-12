///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-kotlin:1.7.0

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.light.Vcnl4040Full
import it.uhde.periph.chips.light.Vcnl4040Minimal

fun main() {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, Vcnl4040Minimal.DEFAULT_ADDRESS).use { connection ->                        // open I²C bus, device address, (bus, address=0x60) → I2CConnection
        val sensor = Vcnl4040Full(connection)                                                      // construct driver, (connection) → Vcnl4040Full
        // checks ID 0x0186, ALS 80 ms on, PS 16 bit / duty 1/160 / 50 mA on

        println("id 0x%04X".format(sensor.deviceId()))                                             // Read the ID register, () → int
        // 0x0186 for the VCNL4040
        println(sensor.readProximity())                                                            // Read proximity, () → int counts
        // PS_DATA; larger = closer
        println(sensor.readLux())                                                                  // Read ambient light, () → double lux
        // ALS_DATA × sensitivity of the current integration time
        println(sensor.readAls())                                                                  // Read raw ALS, () → int counts
        // ALS_DATA, 0–65535
        sensor.setWhiteChannel(true)                                                               // White channel, (on) → void
        // WHITE_EN is active low: true writes 0
        Thread.sleep(100)
        println(sensor.readWhite())                                                                // Read raw white channel, () → int counts
        // WHITE_DATA, 0–65535
        println(Vcnl4040Minimal.alsSensitivity(640))                                               // ALS resolution, (milliseconds) → double lx/count
        // 0.1, 0.05, 0.025, 0.0125 lx/count
        println(Vcnl4040Minimal.alsMaxRange(640))                                                  // ALS range, (milliseconds) → double lx
        // 65535 × sensitivity

        sensor.setAlsIntegrationTime(160)                                                          // ALS integration time, (milliseconds 80/160/320/640) → void
        // 160 ms = 0.05 lx/count, 3276.8 lx range
        println(sensor.getAlsIntegrationTime())                                                    // ALS integration time, () → int ms
        // read back from ALS_CONF
        sensor.setAlsPersistence(2)                                                                // ALS persistence, (count 1/2/4/8) → void
        // consecutive results outside the window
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
        sensor.setPsDuty(160)                                                                      // IRED duty, (ratio 40/80/160/320) → void
        // on/off ratio 1/160
        sensor.setPsIntegrationTime(2.0)                                                           // PS integration time, (t 1/1.5/2/2.5/3/3.5/4/8) → void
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
        sensor.setPsSunlightCancel(true)                                                           // Sunlight cancellation, (on) → void
        // PS_SC_EN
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
        sensor.enableInterrupt(Vcnl4040Minimal.SOURCE_ALS_HIGH or Vcnl4040Minimal.SOURCE_PS_CLOSE)  // Enable sources, (source) → void
        // ALS_INT_EN covers both ALS sources; IllegalStateException in logic-output mode
        println(sensor.pollInterrupt())                                                            // Pending flags, () → int
        // reads and clears INT_FLAG
        sensor.onInterrupt { f -> println("interrupt 0x%02X".format(f)) }                          // Subscribe, (callback(flags), intPin=null) → void
        // falling edge on INT, or poll every 100 ms
        Thread.sleep(10000)
        sensor.offInterrupt()                                                                      // Unsubscribe, () → void
        sensor.disableInterrupt(Vcnl4040Minimal.SOURCE_ALS_HIGH or Vcnl4040Minimal.SOURCE_ALS_LOW
                or Vcnl4040Minimal.SOURCE_PS_CLOSE or Vcnl4040Minimal.SOURCE_PS_AWAY)              // Disable sources, (source) → void
        // clears ALS_INT_EN and PS_INT
    }
}
