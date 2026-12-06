const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const { FXAS21002CMinimal, FXAS21002CFull } = require('../../packages/periph/src/chips/gyroscope/fxas21002c');

console.log('=== FXAS21002C Unit Tests ===');

let passed = 0, failed = 0;

function check(label, cond) {
    if (cond) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

const R = {
    OUT_X_MSB: 0x01, DR_STATUS: 0x07, F_STATUS: 0x08, F_SETUP: 0x09, INT_SRC_FLAG: 0x0B,
    WHO_AM_I: 0x0C, CTRL_REG0: 0x0D, RT_CFG: 0x0E, RT_SRC: 0x0F, RT_THS: 0x10,
    RT_COUNT: 0x11, TEMP: 0x12, CTRL_REG1: 0x13, CTRL_REG2: 0x14, CTRL_REG3: 0x15,
};
const near = (a, b) => Math.abs(a - b) < 1e-9;
const delay = ms => new Promise(r => setTimeout(r, ms));

function make(Cls) {
    const mock = new I2CConnectionMock();
    mock.setRegister(R.WHO_AM_I, [0xD7]);
    return [mock, new Cls(mock)];
}

async function runTests() {
    // Minimal init writes the defaults, ACTIVE last
    {
        const [mock, gyro] = make(FXAS21002CMinimal);
        await gyro.init();
        check('Minimal init CTRL_REG0 = 0x03', mock.registers.get(R.CTRL_REG0) === 0x03);
        check('Minimal init ends Active at 100 Hz', mock.registers.get(R.CTRL_REG1) === 0x0E);
        const w1 = mock.writes.filter(w => w[0] === R.CTRL_REG1).map(w => w[1]);
        check('Minimal init: Standby write precedes ACTIVE', w1[0] === 0x0C && w1[w1.length - 1] === 0x0E);

        // gyro(): big-endian, ±250 dps
        mock.setRegister(R.OUT_X_MSB, [0x01, 0x00, 0x00, 0x00, 0xFF, 0x00]);
        const [x, y, z] = await gyro.gyro();
        const exp = 256 * 7.8125e-3 * Math.PI / 180.0;
        check('gyro() big-endian X', near(x, exp));
        check('gyro() zero Y', y === 0);
        check('gyro() negative Z', near(z, -exp));
    }

    // Wrong WHO_AM_I rejects
    {
        const mock = new I2CConnectionMock();
        mock.setRegister(R.WHO_AM_I, [0xD4]);
        const gyro = new FXAS21002CMinimal(mock);
        let threw = false;
        try { await gyro.init(); } catch (e) { threw = true; }
        check('init rejects wrong WHO_AM_I', threw);
        threw = false;
        try { await gyro.gyro(); } catch (e) { threw = true; }
        check('gyro() rethrows init failure', threw);
    }

    // configure
    {
        const [mock, gyro] = make(FXAS21002CFull);
        await gyro.init();
        await gyro.configure(200, 500, 1, true);
        check('configure() CTRL_REG0 BW=01 FS=10', mock.registers.get(R.CTRL_REG0) === 0x42);
        check('configure() FS_DOUBLE', (mock.registers.get(R.CTRL_REG3) & 0x01) === 1);
        check('configure() DR=010 and Active kept', mock.registers.get(R.CTRL_REG1) === 0x0A | 0x02);
        mock.setRegister(R.OUT_X_MSB, [0x00, 0x64, 0, 0, 0, 0]);
        check('gyroDps() uses doubled sensitivity', near((await gyro.gyroDps())[0], 100 * 31.25e-3));
        check('gyroRaw()', (await gyro.gyroRaw()).join() === '100,0,0');
        for (const args of [[100.5], [100, 300], [100, 250, 3]]) {
            let threw = false;
            try { await gyro.configure(...args); } catch (e) { threw = true; }
            check('configure() rejects ' + JSON.stringify(args), threw);
        }
    }

    // Standby for protected writes, mode restored
    {
        const [mock, gyro] = make(FXAS21002CFull);
        await gyro.init();
        mock.writes.length = 0;
        await gyro.configure(50);
        const w1 = mock.writes.filter(w => w[0] === R.CTRL_REG1 && w.length > 1).map(w => w[1]);
        check('configure() drops to Standby first', (w1[0] & 0x03) === 0);
        check('configure() restores Active last', (w1[w1.length - 1] & 0x03) === 0x02 && ((w1[w1.length - 1] >> 2) & 7) === 4);
    }

    // setMode
    {
        const [mock, gyro] = make(FXAS21002CFull);
        await gyro.init();
        await gyro.setMode('standby');
        check('setMode(standby)', (mock.registers.get(R.CTRL_REG1) & 0x03) === 0);
        await gyro.setMode('ready');
        check('setMode(ready)', (mock.registers.get(R.CTRL_REG1) & 0x03) === 0x01);
        await gyro.setMode('active');
        check('setMode(active)', (mock.registers.get(R.CTRL_REG1) & 0x03) === 0x02);
        let threw = false;
        try { await gyro.setMode('sleep'); } catch (e) { threw = true; }
        check('setMode rejects bad name', threw);

        mock.setRegister(R.TEMP, [0xE2]);
        check('temperature() signed', (await gyro.temperature()) === -30);
        mock.setRegister(R.DR_STATUS, [0x08]);
        check('dataReady() true', (await gyro.dataReady()) === true);
        check('readStatus()', (await gyro.readStatus()) === 0x08);
        mock.setRegister(R.DR_STATUS, [0x07]);
        check('dataReady() false', (await gyro.dataReady()) === false);
        check('whoAmI()', (await gyro.whoAmI()) === 0xD7);
    }

    // reset tolerates the NACK
    {
        const [mock, gyro] = make(FXAS21002CFull);
        await gyro.init();
        mock.failNextWrites(1);
        await gyro.reset();
        check('reset() tolerates NACK, Standby with defaults',
            mock.registers.get(R.CTRL_REG1) === 0x0C && mock.registers.get(R.CTRL_REG0) === 0x03);
        check('reset() wrote RST', mock.writes.some(w => w[0] === R.CTRL_REG1 && w[1] === 0x40));
    }

    // high pass
    {
        const [mock, gyro] = make(FXAS21002CFull);
        await gyro.init();
        await gyro.setHighPass(true, 2);
        check('setHighPass() SEL=10 HPF_EN', (mock.registers.get(R.CTRL_REG0) & 0x1C) === 0x14);
        check('setHighPass() keeps FS', (mock.registers.get(R.CTRL_REG0) & 0x03) === 0x03);
        await gyro.setHighPass(false);
        check('setHighPass(false)', (mock.registers.get(R.CTRL_REG0) & 0x1C) === 0);
    }

    // FIFO
    {
        const [mock, gyro] = make(FXAS21002CFull);
        await gyro.init();
        await gyro.setFifo('circular', 10);
        check('setFifo(circular, 10)', mock.registers.get(R.F_SETUP) === 0x4A);
        await gyro.setFifo('stop', 32);
        check('setFifo(stop, 32)', mock.registers.get(R.F_SETUP) === 0xA0);
        await gyro.setFifo('off');
        check('setFifo(off)', mock.registers.get(R.F_SETUP) === 0x00);
        mock.setRegister(R.F_STATUS, [0xC3]);
        check('fifoCount() masks F_CNT', (await gyro.fifoCount()) === 3);
        mock.setRegister(R.F_STATUS, [0x02]);
        mock.setRegister(R.OUT_X_MSB, [0x00, 0x10, 0x00, 0x20, 0x00, 0x30]);
        const samples = await gyro.readFifo();
        check('readFifo() one burst per sample', samples.length === 2 && samples[0].length === 3);
        check('readFifo() converts to rad/s', near(samples[0][2], 0x30 * 7.8125e-3 * Math.PI / 180.0));
        let threw = false;
        try { await gyro.setFifo('bogus'); } catch (e) { threw = true; }
        check('setFifo rejects mode', threw);
        await gyro.setWrapToOne(true);
        check('setWrapToOne(true)', (mock.registers.get(R.CTRL_REG3) & 0x08) === 0x08);
        await gyro.setWrapToOne(false);
        check('setWrapToOne(false)', (mock.registers.get(R.CTRL_REG3) & 0x08) === 0);
    }

    // rate threshold: 250 dps FS -> THS step 2.0 dps; 100 dps -> THS = 49
    {
        const [mock, gyro] = make(FXAS21002CFull);
        await gyro.init();
        await gyro.setRateThreshold(100.0, 'xz', 5, true, true);
        check('setRateThreshold() RT_CFG', mock.registers.get(R.RT_CFG) === (0x08 | 0x05));
        check('setRateThreshold() RT_THS', mock.registers.get(R.RT_THS) === (0x80 | 49));
        check('setRateThreshold() RT_COUNT', mock.registers.get(R.RT_COUNT) === 5);
        await gyro.setRateThreshold(100000.0);
        check('setRateThreshold() clamps THS', mock.registers.get(R.RT_THS) === 127);
        mock.setRegister(R.RT_SRC, [0x6A]);
        check('readRateThreshold()', (await gyro.readRateThreshold()) === 0x6A);
    }

    // interrupts
    {
        const [mock, gyro] = make(FXAS21002CFull);
        await gyro.init();
        await gyro.setInterruptPin(true, true);
        check('setInterruptPin()', (mock.registers.get(R.CTRL_REG2) & 0x03) === 0x03);
        await gyro.enableInterrupt(FXAS21002CFull.SOURCE_DATA_READY, 1);
        check('enableInterrupt(DRDY, INT1)', (mock.registers.get(R.CTRL_REG2) & 0x0C) === 0x0C);
        await gyro.enableInterrupt(FXAS21002CFull.SOURCE_RATE_THRESHOLD, 2);
        check('enableInterrupt(RT, INT2)', (mock.registers.get(R.CTRL_REG2) & 0x30) === 0x10);
        await gyro.enableInterrupt(FXAS21002CFull.SOURCE_FIFO, 1);
        check('enableInterrupt(FIFO, INT1)', (mock.registers.get(R.CTRL_REG2) & 0xC0) === 0xC0);
        check('enableInterrupt keeps IPOL/PP_OD', (mock.registers.get(R.CTRL_REG2) & 0x03) === 0x03);
        await gyro.disableInterrupt(FXAS21002CFull.SOURCE_DATA_READY);
        check('disableInterrupt(DRDY)', (mock.registers.get(R.CTRL_REG2) & 0x04) === 0);
        mock.setRegister(R.INT_SRC_FLAG, [0x0F]);
        check('pollInterrupt() masks to source bits', (await gyro.pollInterrupt()) === 0x07);
        let threw = false;
        try { await gyro.enableInterrupt(FXAS21002CFull.SOURCE_FIFO, 3); } catch (e) { threw = true; }
        check('enableInterrupt rejects pin', threw);
    }

    // onInterrupt polling
    {
        const [mock, gyro] = make(FXAS21002CFull);
        await gyro.init();
        const seen = [];
        await gyro.onInterrupt(s => seen.push(s));
        mock.setRegister(R.INT_SRC_FLAG, [0x01]);
        await delay(40);
        await gyro.offInterrupt();
        check('onInterrupt() polling dispatches the status', seen.includes(0x01));
    }

    // selfTest
    {
        const [mock, gyro] = make(FXAS21002CFull);
        await gyro.init();
        mock.setRegister(R.OUT_X_MSB, [0x00, 0x10, 0x00, 0x20, 0x00, 0x30]);
        const d = await gyro.selfTest();
        check('selfTest() returns 3 deltas', d.length === 3);
        check('selfTest() restores Active and CTRL_REG0',
            mock.registers.get(R.CTRL_REG1) === 0x0E && mock.registers.get(R.CTRL_REG0) === 0x03);
        check('selfTest() toggled ST', mock.writes.some(w => w[0] === R.CTRL_REG1 && (w[1] & 0x20)));
    }

    console.log(`\n=== DONE: ${passed} passed, ${failed} failed ===`);
    process.exit(failed === 0 ? 0 : 1);
}

runTests().catch(e => { console.error(e); process.exit(1); });
