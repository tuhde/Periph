'use strict';

const { I2CConnection } = require('../../../src/connection/i2c');
const { SGP40Full } = require('../../../src/chips/gas/sgp40');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x59', 16);

const connection = new I2CConnection(I2C_BUS, I2C_ADDR);                 // Create I²C connection, (bus=1, addr=0x59) → Connection
// The sensor has the fixed address 0x59 (no ID register; the serial number is the presence check).
const sensor = new SGP40Full(connection);                                // Create SGP40 driver, (connection) → void
// No bus access yet.

async function main() {
    await sensor.init();                                                 // Read serial number, () → void
    // No measurement is started; the hotplate starts with the first read.
    console.log((await sensor.serialNumber()).toString(16));             // Serial number, () → number (48 bit)
    // Command 0x3682, three CRC-checked words.
    console.log(await sensor.selfTest());                                // Self-test, () → boolean
    // Command 0x280E, 320 ms; true if the result byte is 0xD4.
    console.log(await sensor.read());                                    // Measure VOC signal, () → {voc_raw, voc_index}
    // Command 0x260F with the stored compensation (default 50 %RH / 25 °C), waits 30 ms; call once per second.
    console.log(await sensor.readRaw());                                 // Raw signal, (humidityRh=null, temperatureC=null) → number ticks
    // One SRAW_VOC measurement; the Gas Index Algorithm is not advanced.
    console.log(await sensor.readRaw(45.0, 22.5));                       // Raw signal with live compensation, (humidityRh, temperatureC) → number ticks
    // Humidity and temperature are converted to ticks with CRC; give both or neither.
    console.log(await sensor.readVocIndex());                            // VOC Index, (humidityRh=null, temperatureC=null) → number
    // One raw measurement followed by the Gas Index Algorithm; 0 during the initial blackout.
    sensor.setCompensation(45.0, 22.5);                                  // Store compensation, (humidityRh, temperatureC) → void
    // Used by later read / readRaw / readVocIndex calls; (null, null) restores the defaults.
    sensor.setCompensation(null, null);                                  // Default compensation, (humidityRh, temperatureC) → void
    sensor.resetAlgorithm();                                             // Reset the algorithm, () → void
    // Drops the learned baseline; the 45 s blackout restarts.
    await sensor.heaterOff();                                            // Heater off, () → void
    // Command 0x3615; the next measurement restarts the hotplate (allow warm-up).
    console.log((await sensor.readWord(0x3682)).toString(16));           // Raw read, (command) → number
    // Writes the command, waits 30 ms, reads one CRC-checked word.
    await sensor.writeCommand(0x260F, [0x80, 0x00, 0x66, 0x66]);         // Raw write, (command, data) → void
    // The driver appends a CRC to every parameter word.
    // await sensor.softReset(new I2CConnection(I2C_BUS, 0x00));         // General-call soft reset, (generalCall) → void
    // Resets every general-call device on the bus and clears the algorithm; dedicated buses only.
    await connection.close();
}

main().catch(err => { console.error(err); process.exit(1); });
