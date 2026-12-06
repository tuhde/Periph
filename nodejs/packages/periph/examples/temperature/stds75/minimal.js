'use strict';

const { I2CConnection } = require('periph/src/connection/i2c');
const { STDS75Minimal } = require('periph/src/chips/temperature/stds75');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, STDS75Minimal.I2C_ADDRESS);
    const sensor = new STDS75Minimal(connection);                                   // Create STDS75 driver, (connection)

    for (let i = 0; i < 10; i++) {
        const t = await sensor.readTemperature();                                  // Read temperature, () → number °C
        console.log(`${t.toFixed(3)} °C`);
        await sleep(1000);
    }

    await connection.close();
})();
