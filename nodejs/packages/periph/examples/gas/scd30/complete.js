'use strict';

const { I2CConnection } = require('../../../src/connection/i2c');
const { SCD30Full } = require('../../../src/chips/gas/scd30');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x61', 16);

const connection = new I2CConnection(I2C_BUS, I2C_ADDR);                 // Create I²C connection, (bus=1, addr=0x61) → Connection
// The module has the fixed address 0x61; the bus must support clock stretching (≤ 100 kHz).
const sensor = new SCD30Full(connection);                                // Create SCD30 driver, (connection) → void
// No bus access yet.

async function main() {
    await sensor.init();                                                 // Read firmware/interval, start measuring, () → void
    // Starts the continuous measurement without pressure compensation; stored settings are kept.
    console.log(await sensor.firmwareVersion());                         // Firmware version, () → [major, minor]
    // Command 0xD100.
    console.log(await sensor.read());                                    // Next sample, () → {co2_ppm, temperature_c, humidity_rh}
    // Polls the data-ready status, then reads 18 bytes with six CRCs.
    console.log(await sensor.readCo2());                                 // CO₂ of a fresh sample, () → number ppm
    // Each single-value call waits for its own sample (one interval).
    console.log(await sensor.readTemperature());                         // Temperature of a fresh sample, () → number °C
    // The temperature offset has already been subtracted.
    console.log(await sensor.readHumidity());                            // Humidity of a fresh sample, () → number %RH
    // Compensated for the temperature offset.
    console.log(await sensor.dataReady());                               // New sample available, () → boolean
    // Command 0x0202; usually false right after a read.
    console.log(await sensor.readMeasurement());                         // Current sample without waiting, () → [co2_ppm, temperature_c, humidity_rh]
    // Call after dataReady(); otherwise the values may be stale.

    await sensor.stop();                                                 // Stop measuring, () → void
    // Command 0x0104.
    await sensor.start(101325);                                          // Start measuring, (pressurePa=0 or 70000–140000) → void
    // Pressure compensation with 1013 mbar; overrides the altitude until the next start.
    await sensor.start();                                                // Start measuring, (pressurePa=0) → void
    // 0 switches the pressure compensation off again.

    await sensor.setInterval(5);                                         // Measurement interval, (seconds 2–1800) → void
    // Stored in non-volatile memory; read() waits up to the interval plus 1 s.
    console.log(await sensor.getInterval());                             // Measurement interval, () → number s
    // 5.
    await sensor.setInterval(2);                                         // Measurement interval, (seconds 2–1800) → void
    // Back to the default.
    await sensor.setAutoCalibration(false);                              // Automatic self-calibration, (enabled) → void
    // ASC needs fresh air (≈ 400 ppm) regularly; off is the module default.
    console.log(await sensor.getAutoCalibration());                      // Automatic self-calibration, () → boolean
    // false.
    console.log(await sensor.getForcedCalibration());                    // FRC reference, () → number ppm
    // 400 unless a forced recalibration was applied.
    // await sensor.setForcedCalibration(420);                           // Forced recalibration, (ppm 400–2000) → void
    // Only at a known reference concentration after ≥ 2 minutes of stable measurement.
    await sensor.setTemperatureOffset(1.5);                              // Temperature offset, (kelvin 0–655.35) → void
    // Compensates self-heating; sent in 0.01 K units.
    console.log(await sensor.getTemperatureOffset());                    // Temperature offset, () → number K
    // 1.5.
    await sensor.setAltitude(250);                                       // Altitude compensation, (metres) → void
    // Used while no pressure is given to start().
    console.log(await sensor.getAltitude());                             // Altitude compensation, () → number m
    // 250.

    console.log((await sensor.readWord(0x4600)).toString(16));           // Raw read, (command) → number
    // Writes the command, waits 3 ms, reads one word and checks its CRC.
    await sensor.writeWord(0x4600, 2);                                   // Raw write, (command, value) → void
    // Appends the argument and its CRC.
    await sensor.softReset();                                            // Soft reset, () → void
    // Waits 2 s and restarts the measurement; stored settings survive.
    console.log(await sensor.read());                                    // Next sample, () → {co2_ppm, temperature_c, humidity_rh}
    // First sample after the reset.
    await connection.close();
}

main().catch(err => { console.error(err); process.exit(1); });
