'use strict';

const { I2CConnection } = require('../../../src/connection/i2c');
const { VEML6070Full } = require('../../../src/chips/light/veml6070');

const I2C_BUS = parseInt(process.env.I2C_BUS || '1', 10);
const RSET_KOHM = 300;                                                   // resistor on the RSET pin of the board
const sleep = (ms) => new Promise(r => setTimeout(r, ms));

const connection = new I2CConnection(I2C_BUS, 0x38);                     // Create I²C connection, (bus=1, addr=0x38) → Connection
const connectionMsb = new I2CConnection(I2C_BUS, 0x39);                  // Create I²C connection, (bus=1, addr=0x39) → Connection
const ara = new I2CConnection(I2C_BUS, 0x18);                            // Create I²C connection, (bus=1, addr=0x18) → Connection
const sensor = new VEML6070Full(connection, connectionMsb, ara);         // Create VEML6070 driver, (connection, connectionMsb, araConnection) → void

async function main() {
    await sensor.init();                                                 // Clear ACK, start at 1T, () → void

    // --- UVA monitor -----------------------------------------------------
    // Refresh time for the configured RSET
    const period = sensor.refreshTime(RSET_KOHM);                        // Refresh time, (rsetKohm) → number s
    console.log(`refresh time ${(period * 1000).toFixed(1)} ms at RSET ${RSET_KOHM} kOhm`);

    // UVA steps and irradiance every refresh period for 20 s
    const end = Date.now() + 20000;
    while (Date.now() < end) {
        await sleep(period * 1000);
        const steps = await sensor.readUva();                            // Read UVA, () → number steps
        console.log(`${String(steps).padStart(5)} steps  ${(steps * 0.05 * 100 / (period * 1000)).toFixed(3)} W/m2`);
    }
    await sleep(period * 1000);
    console.log(`irradiance ${(await sensor.readIrradiance(RSET_KOHM)).toFixed(3)} W/m2`);  // Read irradiance, (rsetKohm) → number W/m²

    // Step through the integration times: the count scales with the time
    for (const factor of [0.5, 1, 2, 4]) {
        await sensor.setIntegrationTime(factor);                         // Set integration time, (factor) → void
        await sleep(2 * sensor.refreshTime(RSET_KOHM) * 1000);           // discard the sample in progress
        console.log(`IT ${sensor.getIntegrationTime()}T (cmd 0x${sensor.command().toString(16).padStart(2, '0')}): ${await sensor.readUva()} steps`);
    }
    await sensor.setIntegrationTime(1);

    // Shutdown and wake
    await sensor.shutdown();                                             // Enter shutdown, () → void
    console.log(`shut down, cmd 0x${sensor.command().toString(16).padStart(2, '0')}`);  // Last command byte, () → number
    await sleep(1000);
    await sensor.wake();                                                 // Leave shutdown, () → void
    await sleep(period * 1000);
    console.log(`awake: ${await sensor.readUva()} steps`);

    // ACK output at 102 steps: hold a UV source near the sensor
    await sensor.setAck(true, 145);                                      // Configure ACK, (enabled, thresholdSteps) → void
    await sensor.enableInterrupt(102);                                   // Enable ACK, (thresholdSteps=102) → void
    for (let i = 0; i < 20; i++) {                                       // 10 s of explicit ARA reads
        await sleep(500);
        console.log(`${String(await sensor.readUva()).padStart(5)} steps  ARA ${await sensor.pollInterrupt()}`);  // Read the ARA, () → number
    }
    await sensor.onInterrupt((status) => console.log('  ACK callback', status));  // Subscribe, (callback) → void
    await sleep(10000);                                                  // 10 s of callbacks
    await sensor.offInterrupt();                                         // Unsubscribe, () → void
    await sensor.disableInterrupt();                                     // Disable ACK, () → void
}

main().catch(err => { console.error(err); process.exit(1); });
