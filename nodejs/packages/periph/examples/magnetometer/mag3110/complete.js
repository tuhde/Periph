'use strict';

const { I2CConnection } = require('../../../src/connection/i2c');
const { MAG3110Full } = require('../../../src/chips/magnetometer/mag3110');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x0E', 16);
const sleep = (ms) => new Promise(r => setTimeout(r, ms));

const connection = new I2CConnection(I2C_BUS, I2C_ADDR);                 // Create I²C connection, (bus=1, addr=0x0E) → Connection
// The FXMS3110CD variant answers at 0x0F; the same driver works there.
const sensor = new MAG3110Full(connection);                              // Create MAG3110 driver, (connection) → void

async function main() {
    await sensor.init();                                                 // Check WHO_AM_I, start 80 Hz / OSR 16 with automatic sensor resets, () → void
    // Defaults: CTRL_REG1 = 0x01 (ACTIVE, 80 Hz, OSR 16), CTRL_REG2 = 0x80 (AUTO_MRST_EN).

    console.log((await sensor.whoAmI()).toString(16));                   // Device ID, () → number (0xC4)
    console.log(await sensor.readField());                               // Read magnetic field, () → {x µT, y µT, z µT}
    // Waits for ZYXDR, then burst-reads OUT_X_MSB … OUT_Z_LSB; 0.10 µT/LSB.
    console.log(await sensor.readRaw());                                 // Raw counts, () → {x, y, z}
    // Signed 16-bit counts; ±10000 counts = ±1000 µT.
    console.log(await sensor.heading());                                 // Compass heading, () → number degrees 0–360
    // atan2(y, x); the board must be level (no tilt compensation).
    console.log(await sensor.readTemperature());                         // Die temperature, () → number °C
    // 1 °C/LSB with an untrimmed offset.
    console.log((await sensor.readStatus()).toString(16));               // DR_STATUS, () → number
    console.log(await sensor.pollInterrupt());                           // ZYXDR flag, () → boolean
    await sensor.setRate(10, 32);                                        // Data rate, (odrHz, oversampling=16: 16/32/64/128) → void
    // Nearest ODR = 80 / 2^(DR + OS) Hz; the chip passes through STANDBY.
    console.log(await sensor.getRate());                                 // Data rate, () → {odrHz, oversampling}
    await sensor.setRate(80);
    await sensor.setFastRead(true);                                      // Fast read, (on: boolean) → void
    // Only the MSB registers are read: 256 counts (25.6 µT) resolution.
    console.log(await sensor.readRaw());
    await sensor.setFastRead(false);
    await sensor.setOffsets(100, -200, 50);                              // User offsets, (x, y, z counts ±10000) → void
    console.log(await sensor.getOffsets());                              // User offsets, () → {x, y, z counts}
    await sensor.setOffsets(0, 0, 0);
    await sensor.setRawMode(true);                                       // Raw mode, (raw: boolean) → void
    // RAW = 1 ignores the user offsets (the factory calibration stays applied).
    await sensor.setRawMode(false);
    console.log(await sensor.calibrateOffsets(200));                     // Hard-iron calibration, (samples=100) → {x, y, z counts}
    // Rotate the board while it samples; (max + min) / 2 is stored in the offset registers.
    await sensor.standby();                                              // STANDBY, () → void
    console.log(await sensor.trigger());                                 // Triggered measurement, () → {x µT, y µT, z µT}
    // One measurement from STANDBY (TM = 1); the chip returns to STANDBY.
    await sensor.active();                                               // ACTIVE, () → void
    await sensor.sensorReset();                                          // Magnetic sensor reset, () → void
    // Mag_RST: restores the sensor after a field above full scale; waits until it self-clears.
    await sensor.onInterrupt((x, y, z) => console.log('INT1', x, y, z)); // Data-ready callback, (callback) → void
    // Uses connection.intPin on INT1 when present, otherwise polls at the ODR period.
    await sleep(100);
    await sensor.offInterrupt();                                         // Stop callbacks, () → void
    await connection.close();
}

main().catch(err => { console.error(err); process.exit(1); });
