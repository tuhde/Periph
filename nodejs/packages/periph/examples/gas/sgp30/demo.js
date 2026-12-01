'use strict';

const { I2CConnection } = require('../../../src/connection/i2c');
const { SGP30Full } = require('../../../src/chips/gas/sgp30');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x58', 16);
const DEDICATED_BUS = false;
const sleep = (ms) => new Promise(r => setTimeout(r, ms));
const hex = (v, n) => v.toString(16).padStart(n, '0');

function label(tvoc) {
    if (tvoc < 220) return 'good';
    if (tvoc < 660) return 'moderate';
    if (tvoc < 2200) return 'poor';
    return 'unhealthy';
}

const connection = new I2CConnection(I2C_BUS, I2C_ADDR);                 // Create I²C connection, (bus=1, addr=0x58) → Connection
const sensor = new SGP30Full(connection);                                // Create SGP30 driver, (connection) → void

async function main() {
    await sensor.init();                                                 // Read serial ID, Init_air_quality, () → void

    // --- Identity and self-test ---
    // The serial ID and feature set identify the part. The self-test is a
    // production test that disturbs the air-quality algorithm, so the
    // algorithm is restarted right after it.
    console.log(`serial ${hex(await sensor.serialId(), 12)}, feature set 0x${hex(await sensor.featureSet(), 4)}`);   // Serial ID, () → number / Feature set, () → number
    console.log('self-test passed:', await sensor.selfTest());           // Self-test (220 ms), () → boolean
    await sensor.initAirQuality();                                       // Init_air_quality, () → void

    // --- Humidity compensation ---
    // The SGP30 wants absolute humidity (g/m³). Without a humidity sensor
    // this demo uses a fixed 50 %RH at 25 °C; with one, feed its values every
    // few seconds.
    const ah = await sensor.setHumidityFromRh(50.0, 25.0);               // Humidity from RH and T, (humidityRh, temperatureC) → number g/m³
    console.log(`absolute humidity ${ah.toFixed(2)} g/m3`);
    await sensor.setHumidity(ah);                                        // Absolute humidity, (absoluteHumidityGM3) → void

    // --- Air-quality monitor ---
    // The algorithm needs one measurement per second. The first 15 s are the
    // initialisation phase and return fixed 400 ppm / 0 ppb.
    const start = Date.now();
    for (let second = 0; second < 60; second++) {
        const r = await sensor.read();                                   // Measure air quality, () → {co2eq_ppm, tvoc_ppb}
        if (second % 10 === 0) {
            console.log(`${second} s  CO2eq ${r.co2eq_ppm} ppm  TVOC ${r.tvoc_ppb} ppb (${label(r.tvoc_ppb)})`);
        }
        await sleep(Math.max(0, start + (second + 1) * 1000 - Date.now()));
    }
    console.log(`single values: CO2eq ${await sensor.readCo2eq()} ppm, TVOC ${await sensor.readTvoc()} ppb`);   // CO₂eq, () → number ppm / TVOC, () → number ppb

    // --- Baseline persistence ---
    // The baseline holds what the algorithm learned. Save it regularly (the
    // Sensirion driver integration guide recommends hourly once the sensor
    // has run for 12 h) and restore it after Init_air_quality on the next
    // start-up.
    const [co2eqBase, tvocBase] = await sensor.getBaseline();            // Baseline, () → [co2eq, tvoc]
    console.log(`baseline CO2eq 0x${hex(co2eqBase, 4)}, TVOC 0x${hex(tvocBase, 4)}`);
    await sensor.setBaseline(co2eqBase, tvocBase);                       // Restore baseline, (co2eq, tvoc) → void

    // --- Raw signals ---
    // H₂ and ethanol signals for verification: ln(c/c_ref) = (s_ref - s_out) / 512.
    const [h2, ethanol] = await sensor.readRaw();                        // Raw signals, () → [h2Signal, ethanolSignal]
    console.log(`raw H2 ${h2}, ethanol ${ethanol}`);

    // --- Raw command access ---
    console.log(`feature set via readWord: 0x${hex(await sensor.readWord(0x202F), 4)}`);   // Raw read, (command) → number
    await sensor.writeCommand(0x2061, [0x0B, 0x92]);                     // Raw write, (command, data) → void
    console.log('humidity reset to the 11.57 g/m3 default');

    // --- Soft reset ---
    // The general-call reset reaches every device on the bus that supports
    // the general call, so it is skipped unless the SGP30 has its own bus.
    if (DEDICATED_BUS) {
        const generalCall = new I2CConnection(I2C_BUS, 0x00);
        await sensor.softReset(generalCall);                             // General-call soft reset, (generalCall) → void
        await generalCall.close();
        console.log('soft reset done, algorithm restarted');
    } else {
        console.log('soft reset skipped (shared bus)');
    }
    await connection.close();
}

main().catch(err => { console.error(err); process.exit(1); });
