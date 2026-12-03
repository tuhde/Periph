'use strict';

const { I2CConnection } = require('../../../src/connection/i2c');
const { SPS30Full } = require('../../../src/chips/gas/sps30');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x69', 16);

const connection = new I2CConnection(I2C_BUS, I2C_ADDR);                 // Create I²C connection, (bus=1, addr=0x69) → Connection
const sensor = new SPS30Full(connection);                                // Create SPS30 driver, (connection) → void

async function main() {
    await sensor.init();                                                 // Read article code, start measurement, () → void
    // Article code as presence check, then Start Measurement (0x0010); SEL must be tied to GND.
    console.log(await sensor.articleCode());                             // Article code, () → string
    // Pointer 0xD025, up to 32 ASCII characters, CRC-checked.
    console.log(await sensor.serialNumber());                            // Serial number, () → string
    // Pointer 0xD033, up to 32 ASCII characters.
    console.log(await sensor.dataReady());                               // Data-ready flag, () → boolean
    // Pointer 0x0202; set once per second in measurement mode.
    console.log(await sensor.read());                                    // Mass concentrations, () → {pm1_0, pm2_5, pm4_0, pm10} µg/m³
    // Polls the data-ready flag every 100 ms (up to 4 s), then reads 0x0300.
    console.log(await sensor.readAll());                                 // All ten values, () → object µg/m³, 1/cm³, µm
    // Mass concentrations, number concentrations and the typical particle size.
    console.log(await sensor.readNumberConcentration());                 // Number concentrations, () → {nc0_5 … nc10} 1/cm³
    // Cumulative bins from 0.3 µm up to 0.5, 1.0, 2.5, 4.0 and 10 µm.
    console.log(await sensor.getCleaningInterval());                     // Auto-cleaning interval, () → number s
    // Pointer 0x8004; default 604800 s (7 days), 0 = disabled.
    await sensor.setCleaningInterval(604800);                            // Set auto-cleaning interval, (seconds) → void
    // Stored permanently in non-volatile memory; call rarely.
    await sensor.startFanCleaning();                                     // Manual fan cleaning, () → void
    // Pointer 0x5607, measurement mode only; resolves after the 10 s cleaning.
    console.log((await sensor.readWord(0x0202)).toString('hex'));        // Raw read, (pointer) → Buffer
    // Sets the pointer and reads one CRC-checked word.
    await sensor.writeCommand(0x0104);                                   // Raw write, (pointer, data=[]) → void
    // Pointer plus data words; the driver appends a CRC to every word (here: Stop Measurement).
    await sensor.start();                                                // Start measurement, () → void
    // Pointer 0x0010 with argument 0x03 0x00; the fan starts.
    await sensor.stop();                                                 // Stop measurement, () → void
    // Pointer 0x0104; back to Idle mode (fan off, < 8 mA).
    await sensor.reset();                                                // Software reset, () → void
    // Pointer 0xD304, waits 100 ms; the module comes back in Idle mode.
    await connection.close();
}

main().catch(err => { console.error(err); process.exit(1); });
