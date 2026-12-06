'use strict';
// Minimal example for the PCF8577C — walk one segment across the 32 outputs.
// Constructs the driver with the defaults (direct drive, bank A, all segments off) and
// lights S1…S32 one after the other.

const { I2CConnection } = require('periph/src/connection/i2c');
const { PCF8577CMinimal } = require('periph/src/chips/display/pcf8577c');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, PCF8577CMinimal.I2C_ADDRESS);
    const lcd = new PCF8577CMinimal(connection);                                    // Create PCF8577C driver, (connection)
    await lcd.init();                                                  // Initialise, () → void

    for (let s = 1; s <= 32; s++) {
        await lcd.setSegment(s, true);      // Set segment, (segment 1–32, on=true) → void
        await sleep(100);
        await lcd.setSegment(s, false);     // Set segment, (segment 1–32, on=true) → void
    }
    await lcd.clear();                      // Clear display, () → void

    await connection.close();
})();
