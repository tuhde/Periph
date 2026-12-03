'use strict';

const { I2CConnection } = require('periph/src/connection/i2c');
const { LM75BFull } = require('periph/src/chips/temperature/lm75b');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, LM75BFull.I2C_ADDRESS);
    const sensor = new LM75BFull(connection);                                      // Create LM75B Full driver, (connection)
    await sensor.init();                                                           // Initialise, () → None
                                                                                   // reads Conf once into a shadow copy

    const t = await sensor.readTemperature();                                      // Read temperature, () → number °C
                                                                                   // decodes Temp, 11 bits, 0.125 °C two's complement
    console.log(`temperature ${t.toFixed(3)} °C`);
    console.log('raw', await sensor.readRaw());                                    // Read raw count, () → number
                                                                                   // signed 11-bit count, 0.125 °C per LSB

    console.log('config 0x' + (await sensor.readConfig()).toString(16));           // Read Conf, () → number
                                                                                   // reset value 0x00
    await sensor.writeConfig(0x00);                                                // Write Conf, (value) → None
                                                                                   // bits 7:5 are forced to 0

    await sensor.setTos(30.0);                                                     // Set Tos, (celsius) → None
                                                                                   // rounded to 0.5 °C, clamped to -55..+125 °C
    await sensor.setThyst(28.0);                                                   // Set Thyst, (celsius) → None
                                                                                   // rounded to 0.5 °C, clamped to -55..+125 °C
    console.log('Tos', await sensor.getTos());                                     // Read Tos, () → number °C
                                                                                   // 9 bits, 0.5 °C per LSB
    console.log('Thyst', await sensor.getThyst());                                 // Read Thyst, () → number °C
                                                                                   // 9 bits, 0.5 °C per LSB

    await sensor.setFaultQueue(2);                                                 // Set fault queue, (count) → None
                                                                                   // 1, 2, 4 or 6 consecutive conversions
    await sensor.setOsPolarity(false);                                             // Set OS polarity, (activeHigh) → None
                                                                                   // OS_POL bit, false = active low
    await sensor.setOsMode(true);                                                  // Set OS mode, (interrupt) → None
                                                                                   // OS_COMP_INT bit, true = interrupt mode

    await sensor.shutdown();                                                       // Shut down, () → None
                                                                                   // SHUTDOWN bit, Temp keeps its last value
    console.log('shutdown', await sensor.isShutdown());                            // Read shutdown state, () → boolean
                                                                                   // Conf bit 0
    await sensor.wake();                                                           // Wake, () → None
                                                                                   // next result after <= 100 ms
    await sleep(100);

    await sensor.onInterrupt((temperature) => {                                    // Subscribe to OS, (callback) → None
        console.log(`OS at ${temperature.toFixed(3)} °C`);                         // callback(temperatureC)
    });
    console.log('OS active', await sensor.pollInterrupt());                        // Poll the OS model, () → boolean
                                                                                   // reads Temp (resets an interrupt-mode OS), Tos, Thyst
    await sleep(3000);
    await sensor.offInterrupt();                                                   // Unsubscribe, () → None
                                                                                   // stop delivery

    await sensor.writeConfig(0x00);                                                // Write Conf, (value) → None
                                                                                   // back to the power-on default
    await sensor.setTos(80.0);                                                     // Set Tos, (celsius) → None
    await sensor.setThyst(75.0);                                                   // Set Thyst, (celsius) → None

    await connection.close();
})();
