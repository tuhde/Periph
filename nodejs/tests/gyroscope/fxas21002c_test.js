const { I2CConnection } = require('../../packages/periph/src/connection/i2c_linux');
const { FXAS21002CMinimal, FXAS21002CFull } = require('../../packages/periph/src/chips/gyroscope/fxas21002c');

async function test() {
    console.log('=== FXAS21002C Node.js Hardware Test ===');
    let passed = 0, failed = 0;

    function check(label, cond) {
        if (cond) { console.log('PASS', label); passed++; }
        else { console.log('FAIL', label); failed++; }
    }

    const conn = new I2CConnection(1, 0x20);
    try {
        const gyro = new FXAS21002CMinimal(conn);
        await new Promise(r => setTimeout(r, 300));
        check('Minimal init', true);

        const [x, y, z] = await gyro.gyro();
        check('gyro() returns array of 3 floats', Array.isArray(x) ? false : typeof x === 'number' && typeof y === 'number' && typeof z === 'number');
        console.log(`  Initial reading: x=${x.toFixed(3)} y=${y.toFixed(3)} z=${z.toFixed(3)} rad/s`);

        const gyroFull = new FXAS21002CFull(conn);
        await gyroFull.init();
        check('Full init', true);

        await gyroFull.configure(200, 500, 0, false);
        check('configure()', true);

        await gyroFull.setHighPass(true, 1);
        check('setHighPass(true)', true);

        check('whoAmI() == 0xD7', (await gyroFull.whoAmI()) === 0xD7);

        await gyroFull.setFifo('circular', 10);
        check('setFifo()', true);

        const [x2, y2, z2] = await gyroFull.gyro();
        check('gyro() after config', typeof x2 === 'number' && typeof y2 === 'number' && typeof z2 === 'number');

        const [rx, ry, rz] = await gyroFull.gyroRaw();
        check('gyroRaw() returns array of 3 ints', Number.isInteger(rx) && Number.isInteger(ry) && Number.isInteger(rz));

        const temp = await gyroFull.temperature();
        check('temperature() returns int', Number.isInteger(temp));

        const drdy = await gyroFull.dataReady();
        check('dataReady() returns bool', typeof drdy === 'boolean');

        const count = await gyroFull.fifoCount();
        check('fifoCount() returns int >= 0', Number.isInteger(count) && count >= 0);

        const samples = await gyroFull.readFifo();
        check('readFifo() returns array', Array.isArray(samples));
        await gyroFull.setFifo('off');

        await gyroFull.setMode('standby');
        check('setMode(standby)', true);

        await gyroFull.setMode('active');
        check('setMode(active)', true);

    } catch (e) {
        console.log('FAIL: Hardware test error:', e.message);
        failed++;
    }

    console.log(`\n=== DONE: ${passed} passed, ${failed} failed ===`);
    process.exit(failed === 0 ? 0 : 1);
}

test();