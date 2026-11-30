'use strict';

const { I2CConnection } = require('../../../src/connection/i2c');
const { SCD41Full } = require('../../../src/chips/gas/scd41');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x62', 16);
const sleep = (ms) => new Promise(r => setTimeout(r, ms));

const connection = new I2CConnection(I2C_BUS, I2C_ADDR);                 // Create I²C connection, (bus=1, addr=0x62) → Connection
// The sensor has the fixed address 0x62; keep the bus at 100 kHz or below.
const sensor = new SCD41Full(connection);                                // Create SCD41 driver, (connection) → void
// No bus access yet.

async function main() {
    await sensor.init();                                                 // Stop, read serial, start periodic, () → void
    // Stops a measurement left running (500 ms), then starts the 5 s periodic mode.
    console.log((await sensor.serialNumber()).toString(16));             // Serial number, () → number (48 bit)
    // Command 0x3682; idle only, so the driver stops and restarts the measurement.
    console.log(await sensor.read());                                    // Next sample, () → {co2_ppm, temperature_c, humidity_rh}
    // Polls the data-ready status every 100 ms (up to 6 s), then reads 9 bytes with three CRCs.
    console.log(await sensor.readCo2());                                 // CO₂ of a fresh sample, () → number ppm
    // Each single-value call waits for its own sample (5 s).
    console.log(await sensor.readTemperature());                         // Temperature of a fresh sample, () → number °C
    // The temperature offset has already been subtracted.
    console.log(await sensor.readHumidity());                            // Humidity of a fresh sample, () → number %RH
    // Compensated for the temperature offset.
    console.log(await sensor.dataReady());                               // New sample available, () → boolean
    // Command 0xE4B8; usually false right after a read.
    while (!(await sensor.dataReady())) await sleep(100);                // New sample available, () → boolean
    console.log(await sensor.readMeasurement());                         // Sample without waiting, () → [co2_ppm, temperature_c, humidity_rh]
    // Call after dataReady(); each sample can be read only once.

    await sensor.setTemperatureOffset(4.0);                              // Temperature offset, (kelvin 0–175) → void
    // Idle only: stops (500 ms, the pending sample is lost), writes, restarts.
    console.log(await sensor.getTemperatureOffset());                    // Temperature offset, () → number K
    // About 4.0 (65536/175 steps).
    await sensor.setAltitude(250);                                       // Sensor altitude, (metres 0–65535) → void
    // Pressure compensation from the altitude.
    console.log(await sensor.getAltitude());                             // Sensor altitude, () → number m
    // 250.
    await sensor.setAmbientPressure(101325);                             // Ambient pressure, (pressurePa) → void
    // Sent as 1013 hPa; allowed during measurement, overrides the altitude until reinit().
    await sensor.setAutoCalibration(true);                               // Automatic self-calibration, (enabled) → void
    // ASC is on by default and needs fresh air (≈ 400 ppm) once a week.
    console.log(await sensor.getAutoCalibration());                      // Automatic self-calibration, () → boolean
    // true.
    // console.log(await sensor.forceRecalibration(420));                // Forced recalibration, (ppm) → number correction ppm
    // Only after > 3 minutes in a known, homogeneous concentration.
    // await sensor.persistSettings();                                   // Store settings in the EEPROM, () → void
    // At least 2000 write cycles; use sparingly.
    // await sensor.factoryReset();                                      // Factory reset, () → void
    // Erases the stored settings and the calibration history.

    await sensor.stopPeriodic();                                         // Stop measuring, () → void
    // Command 0x3F86, waits 500 ms.
    console.log(await sensor.measureSingleShot());                       // Single-shot measurement, () → [co2_ppm, temperature_c, humidity_rh]
    // Command 0x219D in idle mode, waits 5 s; discard the first two after power-up.
    console.log(await sensor.measureSingleShotRhtOnly());                // Single-shot T/RH only, () → [temperature_c, humidity_rh]
    // Command 0x2196, waits 50 ms; CO₂ is not measured.
    await sensor.startLowPowerPeriodic();                                // Low-power periodic mode, () → void
    // A sample about every 30 s; read() then waits up to 35 s.
    console.log(await sensor.read());                                    // Next sample, () → {co2_ppm, temperature_c, humidity_rh}
    // First low-power sample.
    await sensor.startPeriodic();                                        // Standard periodic mode, () → void
    // Stops the low-power mode first, then a sample every 5 s.
    console.log(await sensor.selfTest());                                // Self test, () → boolean
    // Blocks 10 s; true means no malfunction.
    console.log((await sensor.readWord(0xE4B8)).toString(16));           // Raw read, (command) → number
    // Writes the command, waits 1 ms, reads one word and checks its CRC.
    await sensor.writeWord(0xE000, 1013);                                // Raw write, (command, value) → void
    // Appends the argument and its CRC; no idle handling.
    await sensor.reinit();                                               // Reload settings from the EEPROM, () → void
    // Unsaved settings (offset, altitude, pressure) are discarded.
    console.log(await sensor.read());                                    // Next sample, () → {co2_ppm, temperature_c, humidity_rh}
    // First sample after the reinit.
    await connection.close();
}

main().catch(err => { console.error(err); process.exit(1); });
