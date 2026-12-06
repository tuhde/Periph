'use strict';

const { I2CConnection } = require('periph/src/connection/i2c');
const { TMP007Minimal } = require('periph/src/chips/temperature/tmp007');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, TMP007Minimal.I2C_ADDRESS);
    const sensor = new TMP007Minimal(connection);                                   // Create TMP007 driver, (connection)
    await sensor.init();                                                           // Check the device ID, () → None

    for (let i = 0; i < 10; i++) {
        const obj = await sensor.objectTemperature();                              // Read object temperature, () → number °C
        const die = await sensor.dieTemperature();                                 // Read die temperature, () → number °C
        console.log(`object ${obj.toFixed(2)} °C, die ${die.toFixed(2)} °C`);
        await sleep(1000);
    }

    await connection.close();
})();
