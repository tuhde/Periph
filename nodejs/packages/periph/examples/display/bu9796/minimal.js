'use strict';

// Minimal example: walk one lit segment across COM0 of the LCD with the
// defaults (1/8 duty, 1/4 bias, 80 Hz, EVR 0, RAM cleared, display on),
// then clear the display.

const { I2CConnection } = require('periph/src/connection/i2c');
const { BU9796Minimal } = require('periph/src/chips/display/bu9796');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, BU9796Minimal.I2C_ADDRESS);
    const lcd = new BU9796Minimal(connection);                                     // Create BU9796 driver, (connection)
    await lcd.init();                                                              // Run start sequence, () → void

    for (let seg = 0; seg < BU9796Minimal.SEGMENTS; seg++) {
        await lcd.setSegment(seg, 0, true);                                        // Set one segment, (seg 0–14, com 0–7, on bool) → void
        console.log(`segment ${seg} on`);
        await sleep(200);
    }
    await lcd.clear();                                                             // Clear all segments, () → void

    await connection.close();
})();
