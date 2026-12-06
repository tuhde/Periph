'use strict';

const { I2CConnection } = require('periph/src/connection/i2c');
const { ITG3200Minimal } = require('periph/src/chips/gyroscope/itg3200');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, ITG3200Minimal.I2C_ADDRESS);
    const gyro = new ITG3200Minimal(connection);                  // Create ITG3200 driver, (connection)
    await gyro.init();                                            // Write the default configuration, () → void

    for (let i = 0; i < 50; i++) {
        const [x, y, z] = await gyro.readGyro();                  // Read angular rates, () → [x, y, z] °/s
        console.log(`x=${x.toFixed(2)} y=${y.toFixed(2)} z=${z.toFixed(2)} °/s`);
        await sleep(100);
    }

    await connection.close();
})();
