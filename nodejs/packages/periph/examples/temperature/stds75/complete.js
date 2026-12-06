'use strict';

const { I2CConnection } = require('periph/src/connection/i2c');
const { STDS75Full } = require('periph/src/chips/temperature/stds75');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, STDS75Full.I2C_ADDRESS);
    const sensor = new STDS75Full(connection);                                      // Create STDS75 Full driver, (connection)
    await sensor.init();                                                           // Initialise, () → None
                                                                                   // reads CONF once into a shadow copy

    const t = await sensor.readTemperature();                                      // Read temperature, () → number °C
                                                                                   // decodes TEMP, two's-complement word / 256
    console.log(`temperature ${t.toFixed(3)} °C`);
    console.log('raw', await sensor.readRaw());                                    // Read raw count, () → number
                                                                                   // signed 16-bit value, raw / 256 = °C

    console.log('config 0x' + (await sensor.readConfig()).toString(16));           // Read CONF, () → number
                                                                                   // reset value 0x00
    await sensor.writeConfig(0x00);                                                // Write CONF, (value) → None
                                                                                   // bit 7 is forced to 0

    await sensor.setTos(30.0);                                                     // Set TOS, (celsius) → None
                                                                                   // rounded to 0.0625 °C, clamped to -55..+125 °C
    await sensor.setThys(28.0);                                                   // Set THYS, (celsius) → None
                                                                                   // rounded to 0.0625 °C, clamped to -55..+125 °C
    console.log('TOS', await sensor.getTos());                                     // Read TOS, () → number °C
                                                                                   // 12 bits, 0.0625 °C per LSB
    console.log('THYS', await sensor.getThys());                                 // Read THYS, () → number °C
                                                                                   // 12 bits, 0.0625 °C per LSB

    await sensor.setResolution(12);                                                // Set resolution, (bits) → None
                                                                                   // RC1:RC0, 9..12 bits (LSB 0.5 .. 0.0625 °C)
    console.log('resolution', await sensor.getResolution());                       // Read resolution, () → number
    console.log('conversion time', sensor.conversionTime());                       // Read conversion time, () → number s
                                                                                   // 0.15 / 0.3 / 0.6 / 1.2 s for 9 / 10 / 11 / 12 bit
    await sensor.setResolution(9);                                                 // Set resolution, (bits) → None

    await sensor.setFaultTolerance(2);                                                 // Set fault tolerance, (count) → None
                                                                                   // 1, 2, 4 or 6 consecutive conversions
    await sensor.setPolarity(false);                                             // Set OS/INT polarity, (activeHigh) → None
                                                                                   // POL bit, false = active low
    await sensor.setThermostatMode(true);                                                  // Set thermostat mode, (interrupt) → None
                                                                                   // M bit, true = interrupt mode

    await sensor.shutdown();                                                       // Shut down, () → None
                                                                                   // SD bit, TEMP keeps its last value
    console.log('shutdown', await sensor.isShutdown());                            // Read shutdown state, () → boolean
                                                                                   // CONF bit 0
    await sensor.wake();                                                           // Wake, () → None
                                                                                   // first result after one conversion time
    await sleep(200);

    await sensor.onInterrupt((temperature) => {                                    // Subscribe to OS, (callback) → None
        console.log(`OS at ${temperature.toFixed(3)} °C`);                         // callback(temperatureC)
    });
    console.log('OS active', await sensor.pollInterrupt());                        // Poll the alert model, () → boolean
                                                                                   // reads TEMP (resets an interrupt-mode OS), TOS, THYS
    await sleep(3000);
    await sensor.offInterrupt();                                                   // Unsubscribe, () → None
                                                                                   // stop delivery

    await sensor.writeConfig(0x00);                                                // Write CONF, (value) → None
                                                                                   // back to the power-on default
    await sensor.setTos(80.0);                                                     // Set TOS, (celsius) → None
    await sensor.setThys(75.0);                                                   // Set THYS, (celsius) → None

    await connection.close();
})();
