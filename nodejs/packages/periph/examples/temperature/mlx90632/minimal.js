'use strict';

const { I2CConnection } = require('periph/src/connection/i2c');
const { MLX90632Minimal } = require('periph/src/chips/temperature/mlx90632');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

// The MLX90632 uses 16-bit register addresses: regBytes = 2.
(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, MLX90632Minimal.I2C_ADDRESS, null, null, 2);  // Create I²C connection, (bus, addr=0x3A, intPin, enPin, regBytes=2)
    const sensor = new MLX90632Minimal(connection);                                // Create MLX90632 driver, (connection)
    await sensor.init();                                                           // Read calibration, () → Promise<void>

    for (let i = 0; i < 10; i++) {
        const { objectC, ambientC } = await sensor.read();                         // Read temperatures, () → {objectC, ambientC} °C
        console.log(`object ${objectC.toFixed(2)} °C  ambient ${ambientC.toFixed(2)} °C`);
        await sleep(1000);
    }

    await connection.close();
})();
