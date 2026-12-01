'use strict';

const { I2CConnection } = require('../../../src/connection/i2c');
const { SGP30Full } = require('../../../src/chips/gas/sgp30');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x58', 16);

const connection = new I2CConnection(I2C_BUS, I2C_ADDR);                 // Create I²C connection, (bus=1, addr=0x58) → Connection
// The sensor has the fixed address 0x58 and is a 1.8 V device (level-shift on 3.3 V hosts).
const sensor = new SGP30Full(connection);                                // Create SGP30 driver, (connection) → void
// No bus access yet.

async function main() {
    await sensor.init();                                                 // Read serial ID, Init_air_quality, () → void
    // The serial ID read is the presence check; Init_air_quality starts the 15 s initialisation phase.
    console.log((await sensor.serialId()).toString(16));                 // Serial ID, () → number (48 bit)
    // Command 0x3682, three CRC-checked words.
    console.log((await sensor.featureSet()).toString(16));               // Feature set, () → number
    // Command 0x202F, e.g. 0x0020.
    console.log(await sensor.selfTest());                                // Self-test, () → boolean
    // Command 0x2032, 220 ms; a production test that disturbs the algorithm, so re-init afterwards.
    await sensor.initAirQuality();                                       // Init_air_quality, () → void
    // Command 0x2003; the next 15 s return 400 ppm / 0 ppb.
    console.log(await sensor.read());                                    // Measure air quality, () → {co2eq_ppm, tvoc_ppb}
    // Command 0x2008, waits 12 ms; call once per second.
    console.log(await sensor.readCo2eq());                               // CO₂eq, () → number ppm
    // One air-quality measurement, CO₂eq word only.
    console.log(await sensor.readTvoc());                                // TVOC, () → number ppb
    // One air-quality measurement, TVOC word only.
    console.log(await sensor.readRaw());                                 // Raw signals, () → [h2Signal, ethanolSignal]
    // Command 0x2050, 25 ms; ln(c/c_ref) = (s_ref - s_out) / 512.
    const [co2eqBase, tvocBase] = await sensor.getBaseline();            // Baseline, () → [co2eq, tvoc]
    // Command 0x2015; store it in non-volatile memory.
    await sensor.setBaseline(co2eqBase, tvocBase);                       // Restore baseline, (co2eq, tvoc) → void
    // Command 0x201E; the driver sends TVOC first, only valid after Init_air_quality.
    await sensor.setHumidity(11.57);                                     // Absolute humidity, (absoluteHumidityGM3) → void
    // Command 0x2061, 8.8 fixed point; 0 turns the compensation off.
    console.log(await sensor.setHumidityFromRh(50.0, 25.0));             // Humidity from RH and T, (humidityRh, temperatureC) → number g/m³
    // About 11.5 g/m³ at 50 %RH and 25 °C.
    console.log((await sensor.readWord(0x202F)).toString(16));           // Raw read, (command) → number
    // Writes the command, waits 10 ms, reads one CRC-checked word.
    await sensor.writeCommand(0x2061, [0x0B, 0x92]);                     // Raw write, (command, data) → void
    // The driver appends a CRC to every parameter word.
    // await sensor.softReset(new I2CConnection(I2C_BUS, 0x00));         // General-call soft reset, (generalCall) → void
    // Resets every general-call device on the bus, then re-runs Init_air_quality; dedicated buses only.
    await connection.close();
}

main().catch(err => { console.error(err); process.exit(1); });
