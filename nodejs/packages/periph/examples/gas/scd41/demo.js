'use strict';

const { I2CConnection } = require('../../../src/connection/i2c');
const { SCD41Full } = require('../../../src/chips/gas/scd41');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x62', 16);
const sleep = (ms) => new Promise(r => setTimeout(r, ms));

function classify(co2) {
    if (co2 < 1000) return 'good';
    if (co2 <= 1500) return 'moderate';
    return 'poor';
}

const connection = new I2CConnection(I2C_BUS, I2C_ADDR);                 // Create I²C connection, (bus=1, addr=0x62) → Connection
const sensor = new SCD41Full(connection);                                // Create SCD41 driver, (connection) → void

async function main() {
    await sensor.init();                                                 // Stop, read serial, start periodic, () → void

    /* --- Identity and settings ---
     * Settings live in RAM until persistSettings(); after power-up they are the
     * EEPROM values (factory: offset 4 K, altitude 0 m, ASC on). */
    console.log('serial %s', (await sensor.serialNumber()).toString(16).padStart(12, '0'));  // Serial number, () → number
    console.log('offset %s K, altitude %d m, ASC %s',
        (await sensor.getTemperatureOffset()).toFixed(2),               // Temperature offset, () → number K
        await sensor.getAltitude(),                                      // Altitude, () → number m
        await sensor.getAutoCalibration());                              // ASC, () → boolean

    /* --- Room air-quality monitor ---
     * Outdoor air is about 420 ppm; above 1000 ppm a room feels stuffy, above
     * 1500 ppm it should be ventilated. A sample arrives every 5 s. */
    const end = Date.now() + 30000;
    while (Date.now() < end) {
        const r = await sensor.read();                                   // Next sample, () → {co2_ppm, temperature_c, humidity_rh}
        console.log('CO2 %s ppm (%s)  %s C  %s %%RH', r.co2_ppm.toFixed(0).padStart(4), classify(r.co2_ppm),
            r.temperature_c.toFixed(2), r.humidity_rh.toFixed(1));
    }

    /* --- Self-heating compensation ---
     * The offset is subtracted from the temperature and the humidity is
     * recomputed; CO2 is not affected. Every setting change costs one sample
     * because the sensor has to be stopped (500 ms) and restarted. */
    const before = await sensor.read();                                  // Next sample, () → {co2_ppm, temperature_c, humidity_rh}
    const oldOffset = await sensor.getTemperatureOffset();               // Temperature offset, () → number K
    await sensor.setTemperatureOffset(oldOffset + 4.0);                  // Temperature offset, (kelvin) → void
    const t = await sensor.readTemperature();                            // Temperature of a fresh sample, () → number °C
    const rh = await sensor.readHumidity();                              // Humidity of a fresh sample, () → number %RH
    console.log('offset +4 K: %s C -> %s C, %s %%RH -> %s %%RH', before.temperature_c.toFixed(2), t.toFixed(2),
        before.humidity_rh.toFixed(1), rh.toFixed(1));
    await sensor.setTemperatureOffset(oldOffset);                        // Temperature offset, (kelvin) → void

    /* --- Altitude and pressure compensation ---
     * CO2 absorption depends on the air density. Give the altitude once (idle
     * only), or feed the current ambient pressure in pascals at any time. */
    const oldAltitude = await sensor.getAltitude();                      // Altitude, () → number m
    await sensor.setAltitude(500);                                       // Altitude, (metres) → void
    console.log('altitude 500 m: CO2 %s ppm', (await sensor.readCo2()).toFixed(0));       // CO₂ of a fresh sample, () → number ppm
    await sensor.setAmbientPressure(95000);                              // Ambient pressure, (pressurePa) → void
    console.log('pressure 95000 Pa: CO2 %s ppm', (await sensor.readCo2()).toFixed(0));    // CO₂ of a fresh sample, () → number ppm
    await sensor.setAltitude(oldAltitude);                               // Altitude, (metres) → void

    /* --- Data-ready --- */
    console.log('data ready:', await sensor.dataReady());               // New sample available, () → boolean
    while (!(await sensor.dataReady())) await sleep(100);                // New sample available, () → boolean
    console.log('sample:', await sensor.readMeasurement());              // Sample without waiting, () → [co2_ppm, temperature_c, humidity_rh]

    /* --- Low-power periodic mode ---
     * About one sample every 30 s at 3.2 mA instead of 15 mA average. */
    await sensor.stopPeriodic();                                         // Stop measuring, () → void
    await sensor.startLowPowerPeriodic();                                // Low-power periodic mode, () → void
    console.log('low power:', await sensor.read());                      // Next sample, () → {co2_ppm, temperature_c, humidity_rh}
    await sensor.startPeriodic();                                        // Standard periodic mode, () → void

    /* --- Single-shot mode ---
     * The SCD41 can also measure on demand: the sensor idles between shots,
     * which is how battery devices reach 0.45 mA average with one shot every
     * 5 minutes. A CO2 shot takes 5 s, a temperature/humidity-only shot
     * 50 ms. The first two readings after power-up are discarded. */
    const periodic = await sensor.read();                                // Next sample, () → {co2_ppm, temperature_c, humidity_rh}
    await sensor.stopPeriodic();                                         // Stop measuring, () → void
    for (let i = 0; i < 2; i++) await sensor.measureSingleShot();        // Single-shot measurement, () → [co2_ppm, temperature_c, humidity_rh]
    const [shotCo2, shotT, shotRh] = await sensor.measureSingleShot();   // Single-shot measurement, () → [co2_ppm, temperature_c, humidity_rh]
    console.log('single shot: CO2 %s ppm, %s C, %s %%RH (periodic: %s ppm, %s C, %s %%RH)',
        shotCo2.toFixed(0), shotT.toFixed(2), shotRh.toFixed(1),
        periodic.co2_ppm.toFixed(0), periodic.temperature_c.toFixed(2), periodic.humidity_rh.toFixed(1));
    const [rhtT, rhtRh] = await sensor.measureSingleShotRhtOnly();       // Single-shot T/RH only, () → [temperature_c, humidity_rh]
    console.log('RHT-only shot: %s C, %s %%RH', rhtT.toFixed(2), rhtRh.toFixed(1));
    await sensor.startPeriodic();                                        // Standard periodic mode, () → void

    /* --- Automatic self-calibration ---
     * ASC learns the 400 ppm baseline from the lowest readings of the past
     * week; in rooms that never see fresh air, disable it and use FRC. */
    const asc = await sensor.getAutoCalibration();                       // ASC, () → boolean
    await sensor.setAutoCalibration(false);                              // ASC, (enabled) → void
    console.log('ASC off:', !(await sensor.getAutoCalibration()));       // ASC, () → boolean
    await sensor.setAutoCalibration(asc);                                // ASC, (enabled) → void

    /* --- Persisting settings ---
     * Settings are lost at power-off unless stored; the EEPROM endures at least
     * 2000 writes, so this is skipped by default. */
    const PERSIST = false;
    if (PERSIST) await sensor.persistSettings();                         // Store settings in the EEPROM, () → void
    console.log('persistSettings skipped');

    /* --- Forced recalibration ---
     * FRC sets the current reading to a known reference concentration. Only do
     * this after > 3 minutes in reference gas (or fresh outdoor air); skipped. */
    const REFERENCE_GAS = false;
    if (REFERENCE_GAS) console.log('FRC correction %d ppm', await sensor.forceRecalibration(420));  // Forced recalibration, (ppm) → number ppm
    console.log('forced recalibration skipped');
    const FACTORY_RESET = false;
    if (FACTORY_RESET) await sensor.factoryReset();                      // Factory reset, () → void

    /* --- Self test, raw access and reinit --- */
    console.log('self test ok:', await sensor.selfTest());               // Self test (10 s), () → boolean
    console.log('raw data-ready word: 0x%s', (await sensor.readWord(0xE4B8)).toString(16).padStart(4, '0'));  // Raw read, (command) → number
    await sensor.writeWord(0xE000, 1013);                                // Raw write, (command, value) → void
    await sensor.reinit();                                               // Reload settings from the EEPROM, () → void
    console.log('after reinit:', await sensor.read());                   // Next sample, () → {co2_ppm, temperature_c, humidity_rh}
    await connection.close();
}

main().catch(err => { console.error(err); process.exit(1); });
