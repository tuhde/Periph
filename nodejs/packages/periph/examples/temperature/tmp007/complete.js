'use strict';

const { I2CConnection } = require('periph/src/connection/i2c');
const { TMP007Full } = require('periph/src/chips/temperature/tmp007');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, TMP007Full.I2C_ADDRESS);
    const sensor = new TMP007Full(connection);                                      // Create TMP007 Full driver, (connection)
    await sensor.init();                                                           // Check the device ID, () → None
                                                                                   // DEVICE_ID must read 0x0078

    console.log('device id 0x' + (await sensor.deviceId()).toString(16));          // Read device ID, () → number
    const obj = await sensor.objectTemperature();                                  // Read object temperature, () → number °C
                                                                                   // waits for the first conversion; TOBJ >> 2 × 0.03125
    const die = await sensor.dieTemperature();                                     // Read die temperature, () → number °C
    console.log(`object ${obj.toFixed(3)} °C, die ${die.toFixed(3)} °C`);
    console.log('raw', await sensor.objectTemperatureRaw(),                        // Read raw object count, () → number
        await sensor.dieTemperatureRaw());                                         // Read raw die count, () → number
                                                                                   // signed 14-bit counts, 0.03125 °C per LSB
    console.log('voltage', (await sensor.sensorVoltage()).toExponential(3), 'V');  // Read thermopile voltage, () → number V
                                                                                   // 156.25 nV per LSB
    console.log('valid', await sensor.dataValid());                                // Read data validity, () → boolean
                                                                                   // TOBJ bit 0 (nDV) = 0
    console.log('ready', await sensor.dataReady());                                // Read conversion-ready flag, () → boolean
                                                                                   // CRTF, cleared by the read
    console.log('status 0x' + (await sensor.readStatus()).toString(16));           // Read STATUS, () → number
                                                                                   // clears latched interrupt-mode flags

    await sensor.setConversionRate(1);                                             // Set conversion rate, (rate) → None
                                                                                   // 0..7; 1 = 2 averages, 0.51 s; restarts the conversion
    console.log('conversion time', await sensor.conversionTime(), 's');            // Read conversion time, () → number s
    await sensor.setTransientCorrection(true);                                     // Set transient correction, (enable) → None
                                                                                   // TC bit, enables the output filter

    await sensor.setObjectLimits(20.0, 40.0);                                      // Set object limits, (low, high) → None
                                                                                   // 0.5 °C resolution, -256..+255.5 °C
    await sensor.setDieLimits(0.0, 60.0);                                          // Set die limits, (low, high) → None
    console.log('object limits', await sensor.getObjectLimits());                  // Read object limits, () → [low, high] °C
    console.log('die limits', await sensor.getDieLimits());                        // Read die limits, () → [low, high] °C
    await sensor.setAlertMode(false);                                              // Set alert mode, (comparator) → None
                                                                                   // false = interrupt mode (flags latch until STATUS is read)

    const coefficients = await sensor.getCoefficients();                           // Read coefficients, () → object
                                                                                   // S0, A1, A2, B0, B1, B2, C2, TC0, TC1
    console.log('coefficients', coefficients);
    await sensor.setCoefficients({ S0: coefficients.S0 });                         // Write coefficients, (object) → None
                                                                                   // volatile registers only, the store command is not supported

    await sensor.enableInterrupt(TMP007Full.SOURCE_CONVERSION_READY);              // Enable interrupt source, (source) → None
                                                                                   // sets the source bit in STATUS_MASK and ALRTEN
    await sensor.onInterrupt((status) => {                                         // Subscribe to ALERT, (callback, intPin = null) → None
        console.log('ALERT status 0x' + status.toString(16));                      // callback(status), falling edge or polling
    });
    await sleep(3000);
    console.log('poll 0x' + (await sensor.pollInterrupt()).toString(16));          // Poll STATUS, () → number
    await sensor.offInterrupt();                                                   // Unsubscribe, () → None
    await sensor.disableInterrupt(TMP007Full.SOURCE_CONVERSION_READY);             // Disable interrupt source, (source) → None

    await sensor.powerDown();                                                      // Power down, () → None
                                                                                   // MOD = 0, registers keep their values
    await sensor.powerUp();                                                        // Power up, () → None
                                                                                   // MOD = 1, first result after one conversion time
    await sensor.reset();                                                          // Reset, () → None
                                                                                   // RST bit, restores the power-on registers, re-checks DEVICE_ID

    await connection.close();
})();
