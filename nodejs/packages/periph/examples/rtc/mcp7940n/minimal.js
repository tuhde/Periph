'use strict';

const { I2CConnection } = require('periph/src/connection/i2c');
const { MCP7940NMinimal } = require('periph/src/chips/rtc/mcp7940n');

function fmt(dt) {
    const p = (v) => String(v).padStart(2, '0');
    return `${dt.year}-${p(dt.month)}-${p(dt.day)} ${p(dt.hour)}:${p(dt.minute)}:${p(dt.second)} weekday ${dt.weekday}`;
}

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, MCP7940NMinimal.I2C_ADDRESS);
    const rtc = new MCP7940NMinimal(connection);                                     // Create MCP7940N driver, (connection)
    await rtc.init();                                                              // Confirm the chip answers (reads only), () → None
    await rtc.setDatetime(2027, 1, 1, 5, 12, 0, 0);                                // Write date/time and start the oscillator, (year, month, day, weekday, hour, minute, second) → None

    for (let i = 0; i < 10; i++) {
        const dt = await rtc.getDatetime();                                        // Read date/time, () → {year, month, day, weekday, hour, minute, second}
        console.log(fmt(dt));
        await new Promise((r) => setTimeout(r, 1000));
    }

    await connection.close();
})();
