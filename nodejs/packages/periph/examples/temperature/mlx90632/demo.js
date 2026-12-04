'use strict';

// Contactless thermometer: prints the product code and chip ID, reads the
// object and ambient temperature once per second for 20 s (aim at a hand, a
// forehead, a cup), changes the emissivity to 0.95 and shows the effect, takes
// one step-mode measurement, prints the raw RAM words and the cycle position
// and finally resets the chip. Switching to the extended range and writing
// the refresh rate are skipped (they alter the EEPROM / the measurement table).

const { I2CConnection } = require('periph/src/connection/i2c');
const { MLX90632Full } = require('periph/src/chips/temperature/mlx90632');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, MLX90632Full.I2C_ADDRESS, null, null, 2);  // Create I²C connection, (bus, addr=0x3A, intPin, enPin, regBytes=2)
    const sensor = new MLX90632Full(connection);                                   // Create MLX90632 Full driver, (connection)
    await sensor.init();                                                           // Read calibration, () → Promise<void>
    const hex = (v) => '0x' + v.toString(16).toUpperCase().padStart(4, '0');

    // --- Identify the sensor ---
    console.log('product code', hex(await sensor.productCode()));                 // Read product code, () → number
    console.log('chip ID', (await sensor.chipId()).map(hex).join(' '));            // Read chip ID, () → [id0, id1, id2]
    console.log('refresh rate', await sensor.getRefreshRate(), 'Hz');             // Read refresh rate, () → number Hz

    // --- Thermometer: 20 s, one reading per second ---
    for (let i = 0; i < 20; i++) {
        const { objectC, ambientC } = await sensor.read();                         // Read temperatures, () → {objectC, ambientC} °C
        console.log(`object ${objectC.toFixed(2)} °C  ambient ${ambientC.toFixed(2)} °C`);
        await sleep(1000);
    }

    // --- Emissivity: 1.0 → 0.95 raises the computed object temperature ---
    const before = await sensor.readObject();                                      // Read object temperature, () → number °C
    sensor.setEmissivity(0.95);                                                    // Set emissivity, (epsilon) → void
    const after = await sensor.readObject();                                       // Read object temperature, () → number °C
    console.log(`emissivity ${sensor.getEmissivity()}: ${before.toFixed(2)} °C → ${after.toFixed(2)} °C`);  // Read emissivity, () → number
    sensor.setEmissivity(1.0);                                                     // Set emissivity, (epsilon) → void

    // --- Step mode: one measurement on demand ---
    await sensor.setMode('step');                                                  // Set mode, (mode) → Promise<void>
    const step = await sensor.measureOnce();                                       // Step measurement, () → {objectC, ambientC} °C
    console.log(`step: object ${step.objectC.toFixed(2)} °C  ambient ${step.ambientC.toFixed(2)} °C`);
    await sensor.setMode('continuous');                                            // Set mode, (mode) → Promise<void>

    // --- Raw data ---
    console.log('ambient only', (await sensor.readAmbient()).toFixed(2));          // Read ambient temperature, () → number °C
    console.log('new data', await sensor.newData());                               // Read new_data flag, () → boolean
    await sensor.clearNewData();                                                   // Clear new_data, () → Promise<void>
    console.log('raw', await sensor.readRaw());                                    // Read raw RAM words, () → number[]
    console.log('cycle position', await sensor.cyclePosition());                   // Read cycle position, () → number
    const status = await sensor.readRegister(0x3FFF);                              // Read register, (address) → number
    console.log('REG_STATUS', hex(status));
    await sensor.writeRegister(0x3FFF, status & ~1);                               // Write register, (address, value) → Promise<void>

    // --- Skipped: they alter the EEPROM / the measurement table ---
    // await sensor.setMeasurementType(true);                                      // Select measurement type, (extended) → Promise<void> (medical version only)
    // await sensor.setRefreshRate(4, true);                                       // Write refresh rate, (hertz, allowEepromWrite) → Promise<void>

    await sensor.softReset();                                                      // Soft reset, () → Promise<void>
    console.log('after reset', (await sensor.readObject()).toFixed(2));            // Read object temperature, () → number °C

    await connection.close();
})();
