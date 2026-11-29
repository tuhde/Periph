'use strict';

// Minimal example: read proximity and ambient light five times a second
// (ALS 80 ms, PS 16 bit, duty 1/160, 50 mA IRED).

const { I2CConnection } = require('periph/src/connection/i2c');
const { VCNL4040Minimal } = require('periph/src/chips/light/vcnl4040');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, VCNL4040Minimal.I2C_ADDRESS);
    const sensor = new VCNL4040Minimal(connection);                         // Create VCNL4040 driver, (connection)
    await sensor.init();                                                    // Run initialization sequence, () → void (checks ID, powers on ALS and PS)

    for (let i = 0; i < 50; i++) {
        const proximity = await sensor.readProximity();                     // Read proximity, () → int counts
        const lux = await sensor.readLux();                                 // Read ambient light, () → float lux
        console.log(`proximity ${proximity}  ${lux.toFixed(1)} lx`);
        await sleep(200);
    }

    await connection.close();
})();
