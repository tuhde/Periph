'use strict';

const { I2CConnection } = require('periph/src/connection/i2c');
const { MAX31341Minimal } = require('periph/src/chips/rtc/max31341');

function fmt(dt) {
    const p = (v) => String(v).padStart(2, '0');
    return `${dt.year}-${p(dt.month)}-${p(dt.day)} ${p(dt.hour)}:${p(dt.minute)}:${p(dt.second)} weekday ${dt.weekday}`;
}

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, MAX31341Minimal.I2C_ADDRESS);
    const rtc = new MAX31341Minimal(connection);                                     // Create MAX31341 driver, (connection)
    await rtc.init();                                                              // Check revision, start oscillator if needed, () → None

    for (let i = 0; i < 10; i++) {
        const dt = await rtc.getDatetime();                                        // Read date/time, () → {year, month, day, weekday, hour, minute, second}
        console.log(fmt(dt));
        await new Promise((r) => setTimeout(r, 1000));
    }

    await connection.close();
})();
