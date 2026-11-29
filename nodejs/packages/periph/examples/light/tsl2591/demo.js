'use strict';

// Demo: a wide-range light meter.
// Prints the ID, reads raw counts and lux once a second for 15 s at medium
// gain, auto-gains while you cover and uncover the sensor, compares the lux
// estimate across all gains and three integration times, sets a threshold
// window with persistence 3 and reports the lux whenever it is left, shows the
// no-persist interrupt, forced interrupts, sleep-after-interrupt, power
// control and reset.

const { I2CConnection } = require('periph/src/connection/i2c');
const { TSL2591Full } = require('periph/src/chips/light/tsl2591');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const GAIN_NAMES = { 0x00: 'low', 0x10: 'medium', 0x20: 'high', 0x30: 'max' };

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, TSL2591Full.I2C_ADDRESS);
    const sensor = new TSL2591Full(connection);                             // Create TSL2591 Full driver, (connection)
    await sensor.init();                                                    // Run initialization sequence, () → void
    console.log('ID 0x' + (await sensor.deviceId()).toString(16));          // Read the ID register, () → int

    // --- Light meter at the default medium gain ---
    // Medium gain and 100 ms suit indoor light; both channels are read in one
    // block so the pair always belongs to the same integration.
    for (let i = 0; i < 15; i++) {
        const { ch0, ch1 } = await sensor.readRaw();                        // Read both channels, () → {ch0, ch1}
        const lux = await sensor.read();                                    // Read illuminance, () → float lux
        console.log(`ch0 ${ch0}  ch1 ${ch1}  ${lux.toFixed(2)} lx`);
        await sleep(1000);
    }

    // --- Auto-gain: cover and uncover the sensor ---
    // The gain steps up in darkness and down in bright light until channel 0
    // lies between 100 and 30 000 counts.
    for (let i = 0; i < 10; i++) {
        const gain = await sensor.autoGain();                               // Auto-gain, (minCount=100, maxCount=30000) → int
        const lux = await sensor.readLux();                                 // Read illuminance, () → float lux
        console.log(`gain ${GAIN_NAMES[gain]}  ${sensor.integrationTime().toFixed(1)} s  ${lux.toFixed(2)} lx`);  // Integration time, () → float s
        await sleep(1000);
    }

    // --- Compare the lux estimate across settings on a constant light ---
    // Every gain/integration pair should give about the same lux; saturated
    // settings are reported instead of a meaningless value.
    for (const atime of [TSL2591Full.ATIME_100MS, TSL2591Full.ATIME_200MS, TSL2591Full.ATIME_400MS]) {
        await sensor.setIntegrationTime(atime);                             // Set integration time, (atime 0–5) → void
        for (const gain of [TSL2591Full.GAIN_LOW, TSL2591Full.GAIN_MEDIUM, TSL2591Full.GAIN_HIGH, TSL2591Full.GAIN_MAX]) {
            await sensor.setGain(gain);                                     // Set ADC gain, (gain) → void
            const { ch0, ch1 } = await sensor.readRaw();                    // Read both channels, () → {ch0, ch1}
            const ms = (sensor.getIntegrationTime() + 1) * 100;             // Current integration setting, () → int
            try {
                const lux = await sensor.readLux();                         // Read illuminance, () → float lux
                const calc = sensor.luxFromRaw(ch0, ch1, gain, atime);      // Lux from counts, (ch0, ch1, gain, atime) → float lux
                console.log(`${ms} ms  ${GAIN_NAMES[sensor.getGain()]}  ${lux.toFixed(2)} lx  (formula ${calc.toFixed(2)})`);  // Current gain, () → int
            } catch (e) {
                console.log(`${ms} ms  ${GAIN_NAMES[gain]}  saturated`);
            }
        }
    }
    await sensor.setIntegrationTime(TSL2591Full.ATIME_100MS);
    await sensor.setGain(TSL2591Full.GAIN_MEDIUM);

    // --- Alarm: report the lux whenever the window is left ---
    // A window of ±50 % around the current channel-0 count with persistence 3
    // ignores short flickers; cover the sensor to trigger it.
    const { ch0 } = await sensor.readRaw();
    const low = Math.floor(ch0 / 2);
    const high = Math.min(65535, Math.floor(ch0 * 3 / 2));
    await sensor.setThresholds(low, high);                                  // Set persist window, (low, high, noPersist=false) → void
    await sensor.setPersistence(3);                                         // Persist filter, (cycles 0–60) → void
    await sensor.clearInterrupt({ both: true });                            // Clear interrupts, ({noPersist=false, both=false}) → void
    await sensor.enableInterrupt(TSL2591Full.SOURCE_ALS);                   // Enable interrupt source, (source) → void
    await sensor.onInterrupt(async () => {                                  // Subscribe, (callback(status), {intPin}) → void
        console.log(`left window: ${(await sensor.readLux()).toFixed(2)} lx`);
    });
    console.log('cover the sensor now');
    await sleep(10000);
    await sensor.offInterrupt();                                            // Unsubscribe, () → void
    for (let i = 0; i < 5; i++) {
        console.log('pending: 0x' + (await sensor.pollInterrupt()).toString(16));  // Pending sources, () → int
        await sleep(1000);
    }
    await sensor.disableInterrupt(TSL2591Full.SOURCE_ALS);                  // Disable interrupt source, (source) → void

    // --- No-persist interrupt ---
    // The no-persist window fires after a single integration outside it.
    await sensor.setThresholds(low, high, true);                            // Set no-persist window, (low, high, noPersist=true) → void
    await sensor.enableInterrupt(TSL2591Full.SOURCE_NO_PERSIST);            // Enable interrupt source, (source) → void
    console.log('cover the sensor briefly');
    for (let i = 0; i < 5; i++) {
        console.log('no-persist pending:', (await sensor.status()).npintr);  // Decoded status, () → {avalid, aint, npintr}
        await sleep(1000);
    }
    await sensor.clearInterrupt({ noPersist: true });                       // Clear interrupts, ({noPersist=false, both=false}) → void
    await sensor.disableInterrupt(TSL2591Full.SOURCE_NO_PERSIST);           // Disable interrupt source, (source) → void

    // --- Forced interrupt and sleep-after-interrupt ---
    // 0xE4 sets both interrupt flags by software; with SAI set the chip powers
    // down after an interrupt cycle until the interrupt is cleared.
    await sensor.forceInterrupt();                                          // Force an interrupt, () → void
    console.log('forced:', await sensor.status());                          // Decoded status, () → {avalid, aint, npintr}
    await sensor.clearInterrupt({ both: true });                            // Clear interrupts, ({noPersist=false, both=false}) → void
    await sensor.setSleepAfterInterrupt(true);                              // Sleep after interrupt, (enabled) → void
    await sensor.setSleepAfterInterrupt(false);                             // Sleep after interrupt, (enabled) → void

    // --- Power control and reset ---
    // disable() powers the chip down; enable() restarts conversion and the first
    // reading waits one integration. reset() restores the Minimal defaults.
    await sensor.disable();                                                 // Power down, () → void
    console.log('valid after disable:', await sensor.dataValid());          // Integration complete, () → bool
    await sensor.enable();                                                  // Power up, () → void
    console.log((await sensor.read()).toFixed(2), 'lx');                    // Read illuminance, () → float lux
    await sensor.reset();                                                   // Reset the chip, () → void
    console.log('after reset: gain', GAIN_NAMES[sensor.getGain()], 'atime', sensor.getIntegrationTime());  // Current settings, () → int

    await connection.close();
})();
