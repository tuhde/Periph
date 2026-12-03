'use strict';

const { Default } = require('opengpio');
const { I2CConnection } = require('periph/src/connection/i2c');
const { GpioOutputPin } = require('periph/src/connection/output_pin');
const { MLX90614Full } = require('periph/src/chips/temperature/mlx90614');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

// Non-contact thermometer: prints the ID and flags, reads object and ambient
// temperature once per second for 30 s (aim at a hot cup, a hand and a wall),
// writes the emissivity 1.0 → 0.95 and back (effective after a power cycle),
// prints the filter configuration, then sleeps and wakes the chip.
// GPIO 4 is wired to SDA through 1 kΩ for wake().
(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, MLX90614Full.I2C_ADDRESS);
    const wakePin = new GpioOutputPin(Default.output({ chip: 0, line: 4 }));
    await wakePin.set(true);
    const sensor = new MLX90614Full(connection, MLX90614Full.I2C_ADDRESS, wakePin); // Create MLX90614 Full driver, (connection, address=0x5A, wakePin=null)
    await sensor.init();                                                           // Initialise, () → None

    // --- Identify the sensor ---
    console.log('ID 0x' + (await sensor.readId()).toString(16));                   // Read device ID, () → bigint
    console.log('flags 0x' + (await sensor.readFlags()).toString(16));             // Read flags, () → number
    console.log('address 0x' + (await sensor.getAddress()).toString(16));          // Read slave address, () → number
    const [toMin, toMax] = await sensor.getRange();                                // Read PWM range, () → [number, number] °C
    console.log(`range ${toMin.toFixed(2)}..${toMax.toFixed(2)} °C`);

    // --- Thermometer: aim at a hot cup, a hand and a wall ---
    for (let i = 0; i < 30; i++) {
        const obj = await sensor.readObjectTemperature();                          // Read object temperature, () → number °C
        const amb = await sensor.readAmbientTemperature();                         // Read ambient temperature, () → number °C
        const raw = await sensor.readRawIr(1);                                     // Read raw IR, (channel) → number
        console.log(`obj ${obj.toFixed(2)} °C / amb ${amb.toFixed(2)} °C  raw IR1 ${raw}`);
        await sleep(1000);
    }
    try {
        console.log(`object 2 ${(await sensor.readObject2Temperature()).toFixed(2)} °C`); // Read object 2 temperature, () → number °C
    } catch (e) {
        console.log('single-zone part: no object 2');
    }
    console.log('TA word 0x' + (await sensor.readRam(0x06)).toString(16));         // Read RAM word, (address) → number

    // --- Emissivity 1.0 → 0.95 and back (effective after a power cycle) ---
    const original = await sensor.getEmissivity();                                 // Read emissivity, () → number
    console.log(`emissivity ${original.toFixed(3)}`);
    await sensor.setEmissivity(0.95);                                              // Write emissivity, (epsilon) → None
    console.log(`emissivity now ${(await sensor.getEmissivity()).toFixed(3)} (EEPROM 0x${(await sensor.readEeprom(0x04)).toString(16)})`); // Read EEPROM word, (address) → number
    await sensor.setEmissivity(original);                                          // Write emissivity, (epsilon) → None
    console.log(`emissivity restored ${(await sensor.getEmissivity()).toFixed(3)}`);

    // --- Filter configuration (rewritten with the current values) ---
    const config = await sensor.getConfig();                                       // Read CONFIG1, () → number
    const firCode = (config >> 8) & 7;
    console.log(`CONFIG1 0x${config.toString(16)}: IIR code ${config & 7}, FIR code ${firCode}, gain code ${(config >> 11) & 7}`);
    await sensor.setFilters(firCode >= 4 ? 128 << (firCode - 4) : 1024, config & 7); // Set filters, (fir, iir) → None
    await sensor.setGain((config >> 11) & 7);                                      // Set gain, (code) → None

    // --- Sleep and wake ---
    await sensor.sleep();                                                          // Enter sleep, () → None
    console.log('sleeping ...');
    await sleep(3000);
    await sensor.wake();                                                           // Wake, () → None
    console.log(`awake: obj ${(await sensor.readObjectTemperature()).toFixed(2)} °C`); // Read object temperature, () → number °C

    await connection.close();
})();
