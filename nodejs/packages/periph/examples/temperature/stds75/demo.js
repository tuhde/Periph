'use strict';

// Resolution sweep (9-12 bit, one reading per conversion time), then thermal watchdog: TOS 30 °C, THYS 28 °C, fault tolerance 2 and the OS output in
// interrupt mode; prints the temperature and the alert state once per second —
// warm the sensor with a finger to trigger it. Then shows shutdown()/wake()
// and restores the defaults (TOS 80 °C, THYS 75 °C).

const { I2CConnection } = require('periph/src/connection/i2c');
const { STDS75Full } = require('periph/src/chips/temperature/stds75');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, STDS75Full.I2C_ADDRESS);
    const sensor = new STDS75Full(connection);                                      // Create STDS75 Full driver, (connection)
    await sensor.init();                                                           // Initialise, () → None

    // --- Power-on configuration ---
    console.log('config 0x' + (await sensor.readConfig()).toString(16));           // Read CONF, () → number
    console.log(`TOS ${await sensor.getTos()} °C, THYS ${await sensor.getThys()} °C`);  // Read TOS, () → number °C; Read THYS, () → number °C

    // --- One reading per conversion time at 9, 10, 11 and 12 bit ---
    for (const bits of [9, 10, 11, 12]) {
        await sensor.setResolution(bits);                                          // Set resolution, (bits) → None
        const wait = sensor.conversionTime();                                      // Read conversion time, () → number s
        const start = Date.now();
        await sleep(wait * 1000);
        const t = await sensor.readTemperature();                                  // Read temperature, () → number °C
        console.log(`${await sensor.getResolution()} bit  ${t.toFixed(4)} °C  after ${((Date.now() - start) / 1000).toFixed(2)} s`);  // Read resolution, () → number
    }
    console.log('raw', await sensor.readRaw());                                    // Read raw value, () → number
    await sensor.setResolution(9);                                                 // Set resolution, (bits) → None
    // --- Thermal watchdog ---
    await sensor.setTos(30.0);                                                     // Set TOS, (celsius) → None
    await sensor.setThys(28.0);                                                   // Set THYS, (celsius) → None
    await sensor.setFaultTolerance(2);                                                 // Set fault tolerance, (count) → None
    await sensor.setThermostatMode(true);                                                  // Set thermostat mode, (interrupt) → None
    console.log(`TOS ${await sensor.getTos()} °C, THYS ${await sensor.getThys()} °C`);  // Read TOS, () → number °C; Read THYS, () → number °C
    console.log('warm the sensor with a finger ...');
    for (let i = 0; i < 30; i++) {
        const t = await sensor.readTemperature();                                  // Read temperature, () → number °C
        const alertActive = await sensor.pollInterrupt();                             // Poll the alert model, () → boolean
        console.log(`${t.toFixed(3)} °C  OS ${alertActive ? 'ACTIVE' : 'inactive'}`);
        await sleep(1000);
    }

    // --- Shutdown and wake ---
    await sensor.shutdown();                                                       // Shut down, () → None
    console.log('shutdown', await sensor.isShutdown());                            // Read shutdown state, () → boolean
    await sleep(2000);
    console.log(`frozen ${(await sensor.readTemperature()).toFixed(3)} °C`);       // Read temperature, () → number °C
    await sensor.wake();                                                           // Wake, () → None
    await sleep(200);
    console.log(`awake ${(await sensor.readTemperature()).toFixed(3)} °C`);        // Read temperature, () → number °C

    // --- Restore the power-on defaults ---
    await sensor.writeConfig(0x00);                                                // Write CONF, (value) → None
    await sensor.setTos(80.0);                                                     // Set TOS, (celsius) → None
    await sensor.setThys(75.0);                                                   // Set THYS, (celsius) → None

    await connection.close();
})();
