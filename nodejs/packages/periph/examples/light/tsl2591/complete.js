'use strict';

// Complete example: exercise every method in the public API.
// Reads lux and the raw channel counts, changes gain and integration time,
// auto-gains, computes lux from raw counts, reads the status, programs both
// threshold windows, persistence and sleep-after-interrupt, uses the
// special-function interrupt commands and interrupt delivery, then powers
// down, up and resets the chip.

const { I2CConnection } = require('periph/src/connection/i2c');
const { TSL2591Full, calculateLux, saturationCount } = require('periph/src/chips/light/tsl2591');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, TSL2591Full.I2C_ADDRESS);
    const sensor = new TSL2591Full(connection);                             // Create TSL2591 Full driver, (connection)
    await sensor.init();                                                    // Run initialization sequence, () → void
    // checks ID 0x50, CONFIG ← 0x10 (medium, 100 ms), ENABLE ← 0x03, waits for AVALID

    console.log((await sensor.deviceId()).toString(16));                    // Read the ID register, () → int
    // 0x50 for the TSL2591 / TSL25911
    console.log(await sensor.read());                                       // Read illuminance, () → float lux
    // throws on a saturated channel
    console.log(await sensor.readLux());                                    // Read illuminance, () → float lux
    // same as read()
    const { ch0, ch1 } = await sensor.readRaw();                            // Read both channels, () → {ch0, ch1}
    // one block read at 0xB4: ch0 visible+IR, ch1 IR
    console.log(ch0, ch1);
    console.log(sensor.luxFromRaw(ch0, ch1, TSL2591Full.GAIN_MEDIUM, TSL2591Full.ATIME_100MS));  // Lux from counts, (ch0, ch1, gain, atime) → float lux
    // pure computation of the ams formula, no bus access
    console.log(calculateLux(ch0, ch1, TSL2591Full.GAIN_MEDIUM, TSL2591Full.ATIME_100MS));        // Lux from counts, (ch0, ch1, gain, atime) → float lux
    // module-level form of luxFromRaw()
    console.log(saturationCount(TSL2591Full.ATIME_100MS));                  // Full-scale count, (atime) → int
    // 36863 at 100 ms, 65535 at 200 ms and longer

    await sensor.setGain(TSL2591Full.GAIN_HIGH);                            // Set ADC gain, (gain GAIN_LOW…GAIN_MAX) → void
    // ≈ 428×; restarts the integration
    console.log(sensor.getGain());                                          // Current gain, () → int
    // GAIN_LOW 0x00 … GAIN_MAX 0x30
    await sensor.setIntegrationTime(TSL2591Full.ATIME_300MS);               // Set integration time, (atime 0–5) → void
    // 300 ms; restarts the integration
    console.log(sensor.getIntegrationTime());                               // Current integration setting, () → int
    // ATIME_100MS 0 … ATIME_600MS 5
    console.log(sensor.integrationTime());                                  // Integration time, () → float s
    // (ATIME + 1) × 0.1
    console.log(await sensor.autoGain());                                   // Auto-gain, (minCount=100, maxCount=30000) → int
    // steps the gain until ch0 lies within the limits
    await sensor.setIntegrationTime(TSL2591Full.ATIME_100MS);

    console.log(await sensor.dataValid());                                  // Integration complete, () → bool
    // STATUS.AVALID
    console.log(await sensor.status());                                     // Decoded status, () → {avalid, aint, npintr}
    // AVALID, AINT and NPINTR bits of STATUS

    await sensor.setThresholds(100, 20000);                                 // Set persist window, (low, high counts 0–65535, noPersist=false) → void
    // AILT/AIHT, compared with channel 0
    await sensor.setThresholds(50, 30000, true);                            // Set no-persist window, (low, high, noPersist=true) → void
    // NPAILT/NPAIHT, bypasses the persist filter
    await sensor.setPersistence(3);                                         // Persist filter, (cycles 0–60) → void
    // 3 consecutive out-of-range cycles raise AINT
    await sensor.setSleepAfterInterrupt(false);                             // Sleep after interrupt, (enabled) → void
    // ENABLE.SAI: power down after an interrupt cycle
    await sensor.enableInterrupt(TSL2591Full.SOURCE_ALS);                   // Enable interrupt source, (source) → void
    // ENABLE.AIEN drives INT on AINT
    await sensor.forceInterrupt();                                          // Force an interrupt, () → void
    // special function 0xE4 sets AINT and NPINTR
    console.log(await sensor.pollInterrupt());                              // Pending sources, () → int
    // reads STATUS and clears what it reports
    await sensor.clearInterrupt({ both: true });                            // Clear interrupts, ({noPersist=false, both=false}) → void
    // 0xE6 ALS, 0xEA no-persist, 0xE7 both
    await sensor.onInterrupt((s) => console.log('interrupt', s.toString(16)));  // Subscribe, (callback(status), {intPin}) → void
    // falling edge on INT, or poll once per integration
    await sleep(10000);
    await sensor.offInterrupt();                                            // Unsubscribe, () → void
    await sensor.disableInterrupt(TSL2591Full.SOURCE_ALS | TSL2591Full.SOURCE_NO_PERSIST);  // Disable interrupt sources, (source) → void
    // clears ENABLE.AIEN / NPIEN

    await sensor.disable();                                                 // Power down, () → void
    // ENABLE.PON = AEN = 0
    await sensor.enable();                                                  // Power up, () → void
    // ENABLE.PON | AEN; first data after one integration
    await sensor.setGain(TSL2591Full.GAIN_LOW);
    await sensor.reset();                                                   // Reset the chip, () → void
    // CONFIG.SRESET, then the Minimal defaults again
    console.log(await sensor.read());

    await connection.close();
})();
