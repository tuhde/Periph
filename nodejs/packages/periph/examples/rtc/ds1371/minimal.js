'use strict';

const { I2CConnection } = require('periph/src/connection/i2c');
const { DS1371Minimal } = require('periph/src/chips/rtc/ds1371');

function iso(dt) {
    const p = (v) => String(v).padStart(2, '0');
    return `${dt.year}-${p(dt.month)}-${p(dt.day)}T${p(dt.hour)}:${p(dt.minute)}:${p(dt.second)}Z`;
}

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, DS1371Minimal.I2C_ADDRESS);
    const rtc = new DS1371Minimal(connection);                                     // Create DS1371 driver, (connection)
    await rtc.init();                                                              // Confirm device presence, () → None

    for (let i = 0; i < 10; i++) {
        const seconds = await rtc.getSeconds();                                    // Read 32-bit counter, () → number s since 1970-01-01 UTC
        const dt = await rtc.getDatetime();                                        // Read UTC date/time, () → {year, month, day, weekday, hour, minute, second}
        console.log(`${seconds}  ${iso(dt)}`);
        await new Promise((r) => setTimeout(r, 1000));
    }

    await connection.close();
})();
