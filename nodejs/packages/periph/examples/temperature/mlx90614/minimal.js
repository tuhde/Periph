'use strict';

const { I2CConnection } = require('periph/src/connection/i2c');
const { MLX90614Minimal } = require('periph/src/chips/temperature/mlx90614');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

// The MLX90614 is an SMBus part: run the I²C bus at 100 kHz or less.
(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, MLX90614Minimal.I2C_ADDRESS);
    const sensor = new MLX90614Minimal(connection);                                // Create MLX90614 driver, (connection, address=0x5A)

    for (let i = 0; i < 10; i++) {
        const t = await sensor.readObjectTemperature();                            // Read object temperature, () → number °C
        console.log(`${t.toFixed(2)} °C`);
        await sleep(1000);
    }

    await connection.close();
})();
