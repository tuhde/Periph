'use strict';

const { I2CConnection } = require('periph/src/connection/i2c');
const { DS1307Minimal } = require('periph/src/chips/rtc/ds1307');

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, 0x68);
    const rtc = new DS1307Minimal(connection);                                     // Create DS1307 driver, (connection)
    await rtc.init();                                                              // Confirm presence (reads SECONDS, no writes), () → None

    const pad = (n) => String(n).padStart(2, '0');
    for (let i = 0; i < 10; i++) {
        const dt = await rtc.getDatetime();                                        // Read the calendar clock, () → {year, month, day, weekday, hour, minute, second}
        console.log(`${dt.year}-${pad(dt.month)}-${pad(dt.day)} ${pad(dt.hour)}:${pad(dt.minute)}:${pad(dt.second)}`);
        await new Promise((r) => setTimeout(r, 1000));
    }

    await connection.close();
})();
