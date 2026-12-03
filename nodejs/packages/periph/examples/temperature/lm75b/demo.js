'use strict';

// Thermal watchdog: Tos 30 °C, Thyst 28 °C, fault queue 2 and the OS output in
// interrupt mode; prints the temperature and the OS state once per second —
// warm the sensor with a finger to trigger it. Then shows shutdown()/wake()
// and restores the defaults (Tos 80 °C, Thyst 75 °C).

const { I2CConnection } = require('periph/src/connection/i2c');
const { LM75BFull } = require('periph/src/chips/temperature/lm75b');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, LM75BFull.I2C_ADDRESS);
    const sensor = new LM75BFull(connection);                                      // Create LM75B Full driver, (connection)
    await sensor.init();                                                           // Initialise, () → None

    // --- Thermal watchdog ---
    await sensor.setTos(30.0);                                                     // Set Tos, (celsius) → None
    await sensor.setThyst(28.0);                                                   // Set Thyst, (celsius) → None
    await sensor.setFaultQueue(2);                                                 // Set fault queue, (count) → None
    await sensor.setOsMode(true);                                                  // Set OS mode, (interrupt) → None
    console.log(`Tos ${await sensor.getTos()} °C, Thyst ${await sensor.getThyst()} °C`);  // Read Tos, () → number °C; Read Thyst, () → number °C
    console.log('warm the sensor with a finger ...');
    for (let i = 0; i < 30; i++) {
        const t = await sensor.readTemperature();                                  // Read temperature, () → number °C
        const osActive = await sensor.pollInterrupt();                             // Poll the OS model, () → boolean
        console.log(`${t.toFixed(3)} °C  OS ${osActive ? 'ACTIVE' : 'inactive'}`);
        await sleep(1000);
    }

    // --- Shutdown and wake ---
    await sensor.shutdown();                                                       // Shut down, () → None
    console.log('shutdown', await sensor.isShutdown());                            // Read shutdown state, () → boolean
    await sleep(2000);
    console.log(`frozen ${(await sensor.readTemperature()).toFixed(3)} °C`);       // Read temperature, () → number °C
    await sensor.wake();                                                           // Wake, () → None
    await sleep(100);
    console.log(`awake ${(await sensor.readTemperature()).toFixed(3)} °C`);        // Read temperature, () → number °C

    // --- Restore the power-on defaults ---
    await sensor.writeConfig(0x00);                                                // Write Conf, (value) → None
    await sensor.setTos(80.0);                                                     // Set Tos, (celsius) → None
    await sensor.setThyst(75.0);                                                   // Set Thyst, (celsius) → None

    await connection.close();
})();
