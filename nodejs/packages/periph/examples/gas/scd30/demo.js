'use strict';

const { I2CConnection } = require('../../../src/connection/i2c');
const { SCD30Full } = require('../../../src/chips/gas/scd30');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x61', 16);
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

function classify(co2) {
    if (co2 < 1000) return 'good';
    if (co2 <= 1500) return 'moderate';
    return 'poor';
}

const connection = new I2CConnection(I2C_BUS, I2C_ADDR);                 // Create I²C connection, (bus=1, addr=0x61) → Connection
const sensor = new SCD30Full(connection);                                // Create SCD30 driver, (connection) → void

async function main() {
    await sensor.init();                                                 // Read firmware/interval, start measuring, () → void

    /* --- Identity and settings ---
     * All settings live in the module's non-volatile memory; the driver does not
     * rewrite them on start-up, so this shows what earlier sessions left behind. */
    const [major, minor] = await sensor.firmwareVersion();               // Firmware version, () → [major, minor]
    console.log(`firmware ${major}.${minor}, interval ${await sensor.getInterval()} s, ` +   // Measurement interval, () → number s
        `ASC ${await sensor.getAutoCalibration()}, FRC ${await sensor.getForcedCalibration()} ppm, ` +   // ASC, () → boolean / FRC reference, () → number ppm
        `offset ${(await sensor.getTemperatureOffset()).toFixed(2)} K, altitude ${await sensor.getAltitude()} m`);  // Temperature offset, () → number K / Altitude, () → number m

    /* --- Room air-quality monitor ---
     * Outdoor air is about 420 ppm; above 1000 ppm a room feels stuffy, above
     * 1500 ppm it should be ventilated. A sample arrives every 2 s. */
    const end = Date.now() + 30000;
    while (Date.now() < end) {
        const r = await sensor.read();                                   // Next sample, () → {co2_ppm, temperature_c, humidity_rh}
        console.log(`CO2 ${r.co2_ppm.toFixed(0)} ppm (${classify(r.co2_ppm)})  ${r.temperature_c.toFixed(2)} C  ${r.humidity_rh.toFixed(1)} %RH`);
    }

    /* --- Self-heating compensation ---
     * The module warms itself by a few kelvin. The offset is subtracted from the
     * temperature, and the humidity is recomputed for the corrected temperature. */
    const before = await sensor.read();                                  // Next sample, () → {co2_ppm, temperature_c, humidity_rh}
    const oldOffset = await sensor.getTemperatureOffset();               // Temperature offset, () → number K
    await sensor.setTemperatureOffset(oldOffset + 2);                    // Temperature offset, (kelvin) → void
    await sleep(4000);
    const t = await sensor.readTemperature();                            // Temperature of a fresh sample, () → number °C
    const h = await sensor.readHumidity();                               // Humidity of a fresh sample, () → number %RH
    console.log(`offset +2 K: ${before.temperature_c.toFixed(2)} C -> ${t.toFixed(2)} C, ` +
        `${before.humidity_rh.toFixed(1)} %RH -> ${h.toFixed(1)} %RH`);
    await sensor.setTemperatureOffset(oldOffset);                        // Temperature offset, (kelvin) → void

    /* --- Altitude and pressure compensation ---
     * CO₂ absorption depends on the air density. Give the altitude once, or the
     * current ambient pressure (in pascals) with every start. */
    const oldAltitude = await sensor.getAltitude();                      // Altitude compensation, () → number m
    await sensor.setAltitude(500);                                       // Altitude compensation, (metres) → void
    console.log(`altitude 500 m: CO2 ${(await sensor.readCo2()).toFixed(0)} ppm`);       // CO₂ of a fresh sample, () → number ppm
    await sensor.start(95000);                                           // Start measuring, (pressurePa) → void
    console.log(`pressure 95000 Pa: CO2 ${(await sensor.readCo2()).toFixed(0)} ppm`);    // CO₂ of a fresh sample, () → number ppm
    await sensor.start();                                                // Start measuring, (pressurePa=0) → void
    await sensor.setAltitude(oldAltitude);                               // Altitude compensation, (metres) → void

    /* --- Automatic self-calibration ---
     * ASC learns the 400 ppm baseline from the lowest readings of the past days;
     * the sensor must see fresh air at least once a week. */
    const asc = await sensor.getAutoCalibration();                       // ASC, () → boolean
    await sensor.setAutoCalibration(true);                               // ASC, (enabled) → void
    console.log('ASC on:', await sensor.getAutoCalibration());           // ASC, () → boolean
    await sensor.setAutoCalibration(asc);                                // ASC, (enabled) → void

    /* --- Data-ready, stop and start --- */
    console.log('data ready:', await sensor.dataReady());                // New sample available, () → boolean
    await sensor.stop();                                                 // Stop measuring, () → void
    await sleep(3000);
    console.log('stopped, data ready:', await sensor.dataReady());       // New sample available, () → boolean
    await sensor.start();                                                // Start measuring, (pressurePa=0) → void
    while (!(await sensor.dataReady())) await sleep(100);                // New sample available, () → boolean
    console.log('restarted:', await sensor.readMeasurement());           // Current sample without waiting, () → [co2_ppm, temperature_c, humidity_rh]

    /* --- Slower interval ---
     * A longer interval saves power; read() waits up to the interval plus 1 s. */
    await sensor.setInterval(5);                                         // Measurement interval, (seconds) → void
    console.log(`interval ${await sensor.getInterval()} s: CO2 ${(await sensor.readCo2()).toFixed(0)} ppm`);  // Measurement interval, () → number s / CO₂, () → number ppm
    await sensor.setInterval(2);                                         // Measurement interval, (seconds) → void

    /* --- Forced recalibration ---
     * FRC sets the current reading to a known reference concentration. Only do
     * this with the sensor in reference gas (or fresh outdoor air) for at least
     * 2 minutes; it is skipped here. */
    const REFERENCE_GAS = false;
    if (REFERENCE_GAS) await sensor.setForcedCalibration(420);           // Forced recalibration, (ppm 400–2000) → void
    console.log(`FRC reference ${await sensor.getForcedCalibration()} ppm (skipped)`);   // FRC reference, () → number ppm

    /* --- Raw commands and reset --- */
    console.log('raw interval word:', await sensor.readWord(0x4600));    // Raw read, (command) → number
    await sensor.writeWord(0x4600, await sensor.getInterval());          // Raw write, (command, value) → void
    await sensor.softReset();                                            // Soft reset, () → void
    console.log('after reset:', await sensor.read());                    // Next sample, () → {co2_ppm, temperature_c, humidity_rh}
    await connection.close();
}

main().catch(err => { console.error(err); process.exit(1); });
