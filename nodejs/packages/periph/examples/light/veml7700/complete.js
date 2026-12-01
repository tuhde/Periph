'use strict';

// Complete example: exercise every method of the VEML7700 Full API.

const { I2CConnection } = require('periph/src/connection/i2c');
const { VEML7700Full } = require('periph/src/chips/light/veml7700');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, VEML7700Full.I2C_ADDRESS);
    const sensor = new VEML7700Full(connection);                            // Create VEML7700 Full driver, (connection)
    await sensor.init();                                                    // Run initialization sequence, () → void
                                                                            // checks ID, gain ×1, 100 ms, powered on

    console.log((await sensor.readId()).toString(16));                      // Read the ID register, () → number
                                                                            // 0xC481 for the 0x10 part
    console.log(await sensor.readLux());                                    // Read illuminance, () → number lx
                                                                            // raw × resolution, linear
    console.log(await sensor.readRaw());                                    // Read ALS count, () → number
                                                                            // 0–65535
    console.log(await sensor.readWhite());                                  // Read WHITE count, () → number
                                                                            // 0–65535, no lux conversion
    console.log(sensor.resolution());                                       // Resolution, () → number lx per count
                                                                            // 0.0672 at gain ×1, 100 ms

    await sensor.setGain(2);                                                // Gain, (gain 0.125/0.25/1/2) → void
                                                                            // waits two integration times
    console.log(sensor.getGain());                                          // Gain, () → number
                                                                            // current ALS_GAIN
    await sensor.setIntegrationTime(200);                                   // Integration time, (ms 25/50/100/200/400/800) → void
                                                                            // waits two integration times
    console.log(sensor.getIntegrationTime());                               // Integration time, () → number ms
                                                                            // current ALS_IT
    await sensor.setGain(1);                                                // Gain, (gain) → void
                                                                            // back to the default
    await sensor.setIntegrationTime(100);                                   // Integration time, (ms) → void
                                                                            // back to the default

    await sensor.setPersistence(4);                                         // Persistence, (count 1/2/4/8) → void
                                                                            // crossings needed before a flag is set
    await sensor.setThresholds(100, 20000);                                 // Threshold window, (low, high) → void
                                                                            // raw counts, ALS_WL / ALS_WH
    console.log(await sensor.getThresholds());                              // Threshold window, () → {low, high}
                                                                            // raw counts
    await sensor.enableThresholdFlags(true);                                // Threshold flags, (enable) → void
                                                                            // ALS_INT_EN; no interrupt pin
    await sleep(500);
    console.log((await sensor.readInterruptFlags()).toString(16));          // Threshold flags, () → number
                                                                            // 0x8000 low, 0x4000 high
    await sensor.enableThresholdFlags(false);                               // Threshold flags, (enable) → void
                                                                            // flags off again

    await sensor.setPowerSaving(2);                                         // Power saving, (mode 1–4, enable=true) → void
                                                                            // refresh 1100 ms at 100 ms integration
    await sensor.setPowerSaving(2, false);                                  // Power saving, (mode, enable) → void
                                                                            // back to continuous measurement

    await sensor.shutdown();                                                // Shut down, () → void
                                                                            // ALS_SD = 1, 0.5 µA, last data kept
    await sensor.wake();                                                    // Wake, () → void
                                                                            // ALS_SD = 0, waits one integration time

    console.log(await sensor.autoRange());                                  // Auto range, () → number lx
                                                                            // keeps the count within 1000–30000

    await connection.close();
})();
