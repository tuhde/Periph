'use strict';

const { I2CConnection } = require('periph/src/connection/i2c');
const { PCF8573Minimal } = require('periph/src/chips/rtc/pcf8573');

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, 0x68);
    const rtc = new PCF8573Minimal(connection);                                    // Create PCF8573 driver, (connection)
    await rtc.init();                                                              // Initialise, () → None (no bus access)

    const pad = (n) => String(n).padStart(2, '0');
    for (let i = 0; i < 10; i++) {
        const t = await rtc.getTime();                                             // Read the clock, () → {month, day, hour, minute}
        console.log(`${pad(t.month)}-${pad(t.day)} ${pad(t.hour)}:${pad(t.minute)}`);
        await new Promise((r) => setTimeout(r, 1000));
    }

    await connection.close();
})();
