'use strict';

// Demo: daylight logger. Prints the ID, then once per second for 30 s the
// auto-ranged lux and the WHITE count with the selected gain and integration
// time; sets a threshold window around the current value with persistence 4
// and prints the threshold flags while you cover and uncover the sensor;
// finally shows the slow refresh of power-saving mode 4 and shuts down.

const { I2CConnection } = require('periph/src/connection/i2c');
const { VEML7700Full } = require('periph/src/chips/light/veml7700');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, VEML7700Full.I2C_ADDRESS);
    const sensor = new VEML7700Full(connection);                            // Create VEML7700 Full driver, (connection)
    await sensor.init();                                                    // Run initialization sequence, () → void

    const id = await sensor.readId();                                       // Read the ID register, () → number
    console.log(`ID 0x${id.toString(16).toUpperCase()}`);

    // --- Daylight logger ---
    // autoRange() picks the gain and integration time that keep the count in
    // 1000–30000, so the same code works from a dark room to direct sunlight.
    for (let i = 0; i < 30; i++) {
        const lux = await sensor.autoRange();                               // Auto range, () → number lx
        const white = await sensor.readWhite();                             // Read WHITE count, () → number
        console.log(`${lux.toFixed(2).padStart(10)} lx  white ${white}  gain x${sensor.getGain()}  ${sensor.getIntegrationTime()} ms`);
        await sleep(1000);
    }

    // --- Threshold window ---
    // The VEML7700 has no interrupt pin: crossing the window sets flags in
    // ALS_INT, which the driver polls. Persistence 4 ignores brief flickers.
    const raw = await sensor.readRaw();                                     // Read ALS count, () → number
    await sensor.setThresholds(Math.floor(raw / 2), Math.min(65535, raw * 2)); // Threshold window, (low, high) → void
    await sensor.setPersistence(4);                                         // Persistence, (count) → void
    await sensor.enableThresholdFlags(true);                                // Threshold flags, (enable) → void
    const { low, high } = await sensor.getThresholds();                     // Threshold window, () → {low, high}
    console.log(`window ${low}..${high} counts: cover and uncover the sensor`);
    for (let i = 0; i < 20; i++) {
        const flags = await sensor.readInterruptFlags();                    // Threshold flags, () → number
        const state = flags & VEML7700Full.FLAG_LOW ? 'below' : flags & VEML7700Full.FLAG_HIGH ? 'above' : 'inside';
        console.log(`count ${await sensor.readRaw()}  flags 0x${flags.toString(16)}  ${state}`);
        await sleep(500);
    }
    await sensor.enableThresholdFlags(false);

    // --- Power saving ---
    // Mode 4 refreshes the result only every few seconds and draws a few µA.
    await sensor.setPowerSaving(4);                                         // Power saving, (mode, enable=true) → void
    console.log('power-saving mode 4: the value updates every few seconds');
    for (let i = 0; i < 10; i++) {
        console.log(`${(await sensor.readLux()).toFixed(2)} lx`);           // Read illuminance, () → number lx
        await sleep(1000);
    }
    await sensor.setPowerSaving(4, false);

    // --- Shutdown ---
    // In shutdown the sensor draws 0.5 µA and keeps the last value readable.
    await sensor.shutdown();                                                // Shut down, () → void
    console.log(`shut down, last value ${(await sensor.readLux()).toFixed(2)} lx`);

    await connection.close();
})();
