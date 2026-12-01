'use strict';

// Minimal example: read UVA, UVB and the UV index once a second
// (100 ms integration, normal dynamic, continuous mode).

const { I2CConnection } = require('periph/src/connection/i2c');
const { VEML6075Minimal } = require('periph/src/chips/light/veml6075');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, VEML6075Minimal.I2C_ADDRESS);
    const sensor = new VEML6075Minimal(connection);                         // Create VEML6075 driver, (connection)
    await sensor.init();                                                    // Run initialization sequence, () → void (checks ID, 100 ms, continuous)

    for (let i = 0; i < 20; i++) {
        const { uva, uvb, uvIndex } = await sensor.read();                  // Read UV, () → {uva, uvb, uvIndex}
        console.log(`UVA ${uva}  UVB ${uvb}  UV index ${uvIndex.toFixed(2)}`);
        await sleep(1000);
    }

    await connection.close();
})();
