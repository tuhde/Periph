'use strict';

const { I2CConnection } = require('periph/src/connection/i2c');
const { MLX90640Minimal } = require('periph/src/chips/temperature/mlx90640');

// The MLX90640 uses 16-bit register addresses: regBytes = 2.
(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, MLX90640Minimal.I2C_ADDRESS, null, null, 2);  // Create I²C connection, (bus, addr=0x33, intPin, enPin, regBytes=2)
    const sensor = new MLX90640Minimal(connection);                                // Create MLX90640 driver, (connection)
    await sensor.init();                                                           // Read the EEPROM calibration, () → Promise<void>

    for (let i = 0; i < 10; i++) {
        const frame = await sensor.readFrame();                                    // Read frame, () → number[768] °C, row-major 24 × 32
        const valid = frame.filter((t) => !Number.isNaN(t));
        const ambient = await sensor.readAmbient();                                // Read ambient, () → number °C
        console.log(`min ${Math.min(...valid).toFixed(1)} °C  max ${Math.max(...valid).toFixed(1)} °C  `
            + `centre ${frame[12 * 32 + 16].toFixed(1)} °C  ambient ${ambient.toFixed(1)} °C`);
    }

    await connection.close();
})();
