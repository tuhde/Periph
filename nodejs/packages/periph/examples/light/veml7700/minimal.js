'use strict';

// Minimal example: read the illuminance once a second
// (gain ×1, 100 ms integration time, power saving off).

const { I2CConnection } = require('periph/src/connection/i2c');
const { VEML7700Minimal } = require('periph/src/chips/light/veml7700');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, VEML7700Minimal.I2C_ADDRESS);
    const sensor = new VEML7700Minimal(connection);                         // Create VEML7700 driver, (connection)
    await sensor.init();                                                    // Run initialization sequence, () → void (checks ID, gain ×1, 100 ms, on)

    for (let i = 0; i < 20; i++) {
        const lux = await sensor.readLux();                                 // Read illuminance, () → number lx
        console.log(`${lux.toFixed(2)} lx`);
        await sleep(1000);
    }

    await connection.close();
})();
