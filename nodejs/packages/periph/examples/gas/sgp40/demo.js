'use strict';

const { I2CConnection } = require('../../../src/connection/i2c');
const { SGP40Full } = require('../../../src/chips/gas/sgp40');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x59', 16);
const sleep = (ms) => new Promise(r => setTimeout(r, ms));

const connection = new I2CConnection(I2C_BUS, I2C_ADDR);                 // Create I²C connection, (bus=1, addr=0x59) → Connection
const sensor = new SGP40Full(connection);                                // Create SGP40 driver, (connection) → void

// Sample once per second; the Gas Index Algorithm assumes that cadence.
async function run(seconds, note) {
    console.log('--- %s ---', note);
    const start = Date.now();
    for (let second = 0; second < seconds; second++) {
        const r = await sensor.read();                                   // Measure VOC signal, () → {voc_raw, voc_index}
        if (second % 5 === 0) console.log('%d s  raw %d  VOC index %d', second, r.voc_raw, r.voc_index);
        await sleep(Math.max(0, start + (second + 1) * 1000 - Date.now()));
    }
}

async function main() {
    await sensor.init();                                                 // Read serial number, () → void

    // --- Identity and self-test ---
    console.log('serial %s', (await sensor.serialNumber()).toString(16).padStart(12, '0'));   // Serial number, () → number
    console.log('self-test passed:', await sensor.selfTest());           // Self-test (320 ms), () → boolean

    // --- VOC index monitor ---
    // The VOC Index stays 0 during the 45 s blackout, then settles around 100 in clean indoor air.
    await run(90, 'default compensation (50 %RH, 25 C)');

    // --- Live compensation ---
    // Feed the values of a humidity sensor (fixed numbers here) for accurate results.
    sensor.setCompensation(40.0, 22.0);                                  // Store compensation, (humidityRh, temperatureC) → void
    console.log('raw with live compensation:', await sensor.readRaw());  // Raw signal, (humidityRh=null, temperatureC=null) → number
    console.log('raw with explicit values:', await sensor.readRaw(60.0, 24.0));   // Raw signal, (humidityRh, temperatureC) → number
    console.log('index:', await sensor.readVocIndex());                  // VOC Index, (humidityRh=null, temperatureC=null) → number

    // --- VOC event ---
    // Hold a marker pen or an alcohol wipe near the sensor: the raw signal drops and the VOC Index rises above 100.
    await run(30, 'VOC event: bring a marker pen near the sensor');

    // --- Back to defaults, heater off and on ---
    sensor.setCompensation(null, null);                                  // Default compensation, (humidityRh, temperatureC) → void
    await sensor.heaterOff();                                            // Heater off, () → void
    await sleep(2000);
    console.log('after heater off, the next read restarts the hotplate:', await sensor.read());   // Measure VOC signal, () → {voc_raw, voc_index}

    // --- Algorithm reset ---
    sensor.resetAlgorithm();                                             // Reset the algorithm, () → void
    await run(50, 'after resetAlgorithm: the blackout restarts (index 0 for 45 s)');

    // --- Raw command access ---
    console.log('serial via readWord: 0x%s', (await sensor.readWord(0x3682)).toString(16));   // Raw read, (command) → number
    await sensor.writeCommand(0x3615);                                   // Raw write, (command, data) → void
    console.log('heater switched off via writeCommand');

    // --- Soft reset ---
    // The general-call reset reaches every device on the bus that supports the general call, so it is skipped
    // unless the SGP40 has its own bus.
    const DEDICATED_BUS = false;
    if (DEDICATED_BUS) {
        await sensor.softReset(new I2CConnection(I2C_BUS, 0x00));        // General-call soft reset, (generalCall) → void
        console.log('soft reset done, algorithm cleared');
    } else {
        console.log('soft reset skipped (shared bus)');
    }
    await connection.close();
}

main().catch(err => { console.error(err); process.exit(1); });
