'use strict';

// Minimal example: read the illuminance once a second (medium gain ≈ 25×, 100 ms, continuous).

const { I2CConnection } = require('periph/src/connection/i2c');
const { TSL2591Minimal } = require('periph/src/chips/light/tsl2591');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, TSL2591Minimal.I2C_ADDRESS);
    const sensor = new TSL2591Minimal(connection);                          // Create TSL2591 driver, (connection)
    await sensor.init();                                                    // Run initialization sequence, () → void (checks ID, waits for AVALID)

    for (let i = 0; i < 10; i++) {
        console.log((await sensor.read()).toFixed(2), 'lx');                // Read illuminance, () → float lux
        await sleep(1000);
    }

    await connection.close();
})();
