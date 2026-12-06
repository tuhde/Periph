const { I2CConnection } = require('../../src/connection/i2c_linux');
const { FXAS21002CMinimal } = require('../../src/chips/gyroscope/fxas21002c');

const conn = new I2CConnection(1, 0x20);
const gyro = new FXAS21002CMinimal(conn);

async function loop() {
    const [x, y, z] = await gyro.gyro();  // Read angular rate, () -> [float, float, float] rad/s
    console.log(`x=${x.toFixed(3)} y=${y.toFixed(3)} z=${z.toFixed(3)} rad/s`);
    setTimeout(loop, 100);
}

loop().catch(console.error);
