'use strict';

// Demo: presence-activated display light. Prints the ID and settings, reads
// proximity and lux every 0.2 s for 10 s, calibrates the cancellation with
// nothing in front of the sensor, reports close/away and room-light events
// for 15 s, steps through the ALS integration times, the PS resolutions and
// IRED currents, shows active-force mode and the logic output, then powers
// both sensors down.

const { I2CConnection } = require('periph/src/connection/i2c');
const { VCNL4200Full, alsSensitivity, alsMaxRange } = require('periph/src/chips/light/vcnl4200');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const S = VCNL4200Full;
const ALL = S.SOURCE_PS_CLOSE | S.SOURCE_PS_AWAY | S.SOURCE_ALS_HIGH | S.SOURCE_ALS_LOW;

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, VCNL4200Full.I2C_ADDRESS);
    const sensor = new VCNL4200Full(connection);                            // Create VCNL4200 Full driver, (connection)
    await sensor.init();                                                    // Run initialization sequence, () → void
    console.log('ID 0x' + (await sensor.deviceId()).toString(16));          // Read the ID register, () → int
    console.log('ALS integration', await sensor.getAlsIntegrationTime(), 'ms');  // ALS integration time, () → int ms

    /* Live readings: move a hand towards the sensor. The proximity count
       rises as more IRED light is reflected; the lux value follows the room. */
    for (let i = 0; i < 50; i++) {
        const p = await sensor.readProximity();                             // Read proximity, () → int counts
        const lx = await sensor.readLux();                                  // Read ambient light, () → float lux
        const w = await sensor.readWhite();                                 // Read raw white channel, () → int counts
        const a = await sensor.readAls();                                   // Read raw ALS, () → int counts
        console.log(`proximity ${p}  ${lx.toFixed(1)} lx  white ${w}  als ${a}`);
        await sleep(200);
    }

    /* Calibrate the cancellation: with nothing in front of the sensor the
       count is cross talk from the cover glass; subtracting it makes
       "no target" read close to 0. */
    console.log('remove any object in front of the sensor');
    await sleep(3000);
    let sum = 0;
    for (let i = 0; i < 8; i++) sum += await sensor.readProximity();
    await sensor.setPsCancellation(Math.floor(sum / 8));                    // Cancellation, (level 0–65535) → void
    console.log('cancellation level', Math.floor(sum / 8));

    /* Close/away window: above the high threshold the PS reports "close",
       below the low threshold "away"; persistence 2 ignores single noisy
       samples and smart persistence keeps the response fast. The ALS window
       reports a change of the room light. */
    await sensor.setPsThresholds(300, 1000);                                // PS window, (low away, high close) → void
    console.log('PS window', await sensor.getPsThresholds());               // PS window, () → {low, high}
    await sensor.setPsPersistence(2);                                       // PS persistence, (count 1–4) → void
    await sensor.setPsSmartPersistence(true);                               // Smart persistence, (on) → void
    await sensor.setPsSunlight(true, true);                                 // Sunlight, (cancel, doubleImmunity, capability1_5x, outputFF) → void
    const als = await sensor.readAls();
    await sensor.setAlsThresholds(Math.floor(als / 2), Math.min(65535, als * 2));  // ALS window, (low, high counts) → void
    console.log('ALS window', await sensor.getAlsThresholds());             // ALS window, () → {low, high}
    await sensor.setAlsPersistence(4);                                      // ALS persistence, (count 1/2/4/8) → void
    await sensor.setAlsInterruptChannel(false);                             // ALS interrupt channel, (white) → void
    await sensor.status();                                                  // Interrupt flags, () → int (clears stale flags)
    await sensor.enableInterrupt(ALL);                                      // Enable sources, (source) → void
    await sensor.onInterrupt(async (flags) => {                             // Subscribe, (callback(flags), {intPin}) → void
        if (flags & S.SOURCE_PS_CLOSE) console.log('close: wake the display');
        if (flags & S.SOURCE_PS_AWAY) console.log('away: dim the display');
        if (flags & (S.SOURCE_ALS_HIGH | S.SOURCE_ALS_LOW)) console.log('room light changed');
        if (flags & S.FLAG_SUNLIGHT_PROTECT) console.log('PS sunlight protection');
        if (flags & S.FLAG_PS_SATURATED) console.log('PS saturated');
    });
    console.log('wave a hand in front of the sensor for 15 s');
    await sleep(15000);
    await sensor.offInterrupt();                                            // Unsubscribe, () → void
    console.log('pending', await sensor.pollInterrupt());                   // Pending flags, () → int
    await sensor.disableInterrupt(ALL);                                     // Disable sources, (source) → void

    /* ALS integration times: longer integration gives finer resolution but a
       smaller range. */
    for (const ms of [50, 100, 200, 400]) {
        await sensor.setAlsIntegrationTime(ms);                             // ALS integration time, (milliseconds) → void
        await sleep(ms * 2);
        console.log(`${ms} ms  ${alsSensitivity(ms)} lx/count  range ${alsMaxRange(ms).toFixed(1)} lx  ${(await sensor.readLux()).toFixed(2)} lx`);
    }
    await sensor.setAlsIntegrationTime(50);

    /* PS resolution and IRED current: 12-bit output saturates at 4095; a
       higher IRED current reaches further but costs current (average = pulse
       current × duty ratio). */
    for (const bits of [12, 16]) {
        await sensor.setPsResolution(bits);                                 // PS resolution, (bits 12/16) → void
        for (const ma of [50, 75, 100, 120, 140, 160, 180, 200]) {
            await sensor.setLedCurrent(ma);                                 // IRED current, (milliamperes) → void
            await sleep(50);
            console.log(`${bits} bit  ${ma} mA  proximity ${await sensor.readProximity()}`);
        }
    }
    await sensor.setLedCurrent(50);
    await sensor.setPsDuty(320);                                            // IRED duty, (ratio 160/320/640/1280) → void
    await sensor.setPsIntegrationTime(1.5);                                 // PS integration time, (t) → void
    await sensor.setPsMultiPulse(2);                                        // Multi-pulse, (count 1/2/4/8) → void

    /* Active force: the PS stays in standby and measures only when
       triggered, the lowest-power way to sample proximity. */
    await sensor.setPsActiveForce(true);                                    // Active-force mode, (on) → void
    for (let i = 0; i < 5; i++) {
        console.log('triggered proximity', await sensor.triggerPs());       // One PS measurement, () → int counts
        await sleep(500);
    }
    await sensor.setPsActiveForce(false);

    /* Logic output: INT follows the close/away state directly, e.g. to gate
       a backlight without the host. */
    await sensor.setPsLogicOutput(true);                                    // Logic-output mode, (on) → void
    console.log('INT is now a close/away output for 5 s');
    await sleep(5000);
    await sensor.setPsLogicOutput(false);

    /* Shut down: both sensors stop measuring; the IRED is off. */
    await sensor.psDisable();                                               // PS off, () → void
    await sensor.alsDisable();                                              // ALS off, () → void
    await sensor.psEnable();                                                // PS on, () → void
    await sensor.alsEnable();                                               // ALS on, () → void
    await sensor.psDisable();
    await sensor.alsDisable();
    console.log('both sensors shut down');

    await connection.close();
})();
