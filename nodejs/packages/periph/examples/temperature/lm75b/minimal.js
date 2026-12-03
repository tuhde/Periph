'use strict';

const { I2CConnection } = require('periph/src/connection/i2c');
const { LM75BMinimal } = require('periph/src/chips/temperature/lm75b');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, LM75BMinimal.I2C_ADDRESS);
    const sensor = new LM75BMinimal(connection);                                   // Create LM75B driver, (connection)

    for (let i = 0; i < 10; i++) {
        const t = await sensor.readTemperature();                                  // Read temperature, () → number °C
        console.log(`${t.toFixed(3)} °C`);
        await sleep(1000);
    }

    await connection.close();
})();
