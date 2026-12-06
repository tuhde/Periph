'use strict';

// Demo: non-contact thermometer with alarm. Four averages (1.01 s), object limits
// 20 °C..40 °C in interrupt mode with only the object high/low sources enabled,
// monitoring for 30 s, then comparator mode with a 35 °C / 30 °C hysteresis and
// power-down.

const { I2CConnection } = require('periph/src/connection/i2c');
const { TMP007Full } = require('periph/src/chips/temperature/tmp007');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, TMP007Full.I2C_ADDRESS);
    const sensor = new TMP007Full(connection);                                      // Create TMP007 Full driver, (connection)
    await sensor.init();                                                           // Check the device ID, () → None

    // --- Four averages (1.01 s), transient correction on ---
    await sensor.setConversionRate(2);                                             // Set conversion rate, (rate) → None
    await sensor.setTransientCorrection(true);                                     // Set transient correction, (enable) → None
    console.log('conversion time', await sensor.conversionTime(), 's');            // Read conversion time, () → number s

    // --- Object limits 20..40 °C, interrupt mode, object high/low sources only ---
    await sensor.setObjectLimits(20.0, 40.0);                                      // Set object limits, (low, high) → None
    await sensor.setDieLimits(-20.0, 80.0);                                        // Set die limits, (low, high) → None
    await sensor.setAlertMode(false);                                              // Set alert mode, (comparator) → None
    await sensor.enableInterrupt(TMP007Full.SOURCE_OBJECT_HIGH | TMP007Full.SOURCE_OBJECT_LOW); // Enable interrupt sources, (source) → None
    console.log('object limits', await sensor.getObjectLimits());                  // Read object limits, () → [low, high] °C

    // --- Monitor for 30 s ---
    const start = Date.now();
    while (Date.now() - start < 30000) {
        while (!(await sensor.dataReady())) await sleep(50);                       // Read conversion-ready flag, () → boolean
        if (!(await sensor.dataValid())) {                                         // Read data validity, () → boolean
            console.log('invalid sample');
            continue;
        }
        const obj = await sensor.objectTemperature();                              // Read object temperature, () → number °C
        const die = await sensor.dieTemperature();                                 // Read die temperature, () → number °C
        const volts = await sensor.sensorVoltage();                                // Read thermopile voltage, () → number V
        const status = await sensor.readStatus();                                  // Read STATUS, () → number
        console.log(`object ${obj.toFixed(2)} °C  die ${die.toFixed(2)} °C  ${(volts * 1e6).toFixed(2)} µV  status 0x${status.toString(16)}`);
        const flags = (await sensor.pollInterrupt()) | status;                     // Poll STATUS, () → number
        if (flags & TMP007Full.SOURCE_OBJECT_HIGH) console.log(`ALERT: object above limit, ${obj.toFixed(2)} °C`);
        if (flags & TMP007Full.SOURCE_OBJECT_LOW) console.log(`ALERT: object below limit, ${obj.toFixed(2)} °C`);
    }

    // --- Comparator mode: 35 °C high, 30 °C low (hysteresis) ---
    await sensor.setObjectLimits(30.0, 35.0);                                      // Set object limits, (low, high) → None
    await sensor.setAlertMode(true);                                               // Set alert mode, (comparator) → None
    await sensor.disableInterrupt(TMP007Full.SOURCE_OBJECT_HIGH | TMP007Full.SOURCE_OBJECT_LOW); // Disable interrupt sources, (source) → None
    console.log('comparator mode, limits', await sensor.getObjectLimits());        // Read object limits, () → [low, high] °C

    // --- Power down, then resume and reset ---
    await sensor.powerDown();                                                      // Power down, () → None
    await sleep(1000);
    await sensor.powerUp();                                                        // Power up, () → None
    await sensor.reset();                                                          // Reset, () → None

    await connection.close();
})();
