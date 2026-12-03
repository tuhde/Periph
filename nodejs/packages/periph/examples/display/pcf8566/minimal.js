'use strict';
// Minimal example for the PCF8566 — a four-digit counter on a 7-segment LCD.

const { I2CConnection } = require('periph/src/connection/i2c');
const { PCF8566Minimal } = require('periph/src/chips/display/pcf8566');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, PCF8566Minimal.I2C_ADDRESS);
    const lcd = new PCF8566Minimal(connection);                                    // Create PCF8566 driver, (connection)
    await lcd.init();                                                              // Initialise, () → void

    for (let n = 0; n < 20; n++) {
        for (let pos = 0; pos < 4; pos++) {
            const digit = Math.floor(n / 10 ** (3 - pos)) % 10;
            await lcd.setDigit7seg(pos, PCF8566Minimal.SEVEN_SEG[digit]);          // Write one digit, (position 0–11, segments) → void
        }
        console.log(n);
        await sleep(1000);
    }

    await connection.close();
})();
