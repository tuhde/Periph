'use strict';

const { I2CConnection } = require('periph/src/connection/i2c');
const { MCP7940NFull } = require('periph/src/chips/rtc/mcp7940n');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

function fmt(dt) {
    const p = (v) => String(v).padStart(2, '0');
    return `${dt.year}-${p(dt.month)}-${p(dt.day)} ${p(dt.hour)}:${p(dt.minute)}:${p(dt.second)}`;
}

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, MCP7940NFull.I2C_ADDRESS);
    const rtc = new MCP7940NFull(connection);                                        // Create MCP7940N Full driver, (connection)
    await rtc.init();                                                              // Confirm the chip answers, () → None

    // --- Power-fail time-stamps ---
    // Read them first: writing the weekday register (setDatetime, enableBattery)
    // clears PWRFAIL and the stamps.
    if (await rtc.powerFailed()) {                                                 // Read PWRFAIL, () → boolean
        console.log('power failed:', await rtc.readPowerFailTimes());              // Read time-stamps, () → {powerDown, powerUp}
    } else {
        console.log('no power failure logged');
    }

    // --- Set the clock from the host and start the oscillator ---
    const now = new Date();
    await rtc.setDatetime(now.getFullYear(), now.getMonth() + 1, now.getDate(),    // Write date/time, ST = 1, (year, month, day, weekday, hour, minute, second) → None
        now.getDay(), now.getHours(), now.getMinutes(), now.getSeconds());
    await rtc.enableBattery(true);                                                 // VBATEN = 1: keep time on VBAT, (on) → None
    const start = Date.now();
    while (!(await rtc.oscillatorRunning()) && Date.now() - start < 5000) {        // Read OSCRUN, () → boolean
        await sleep(100);
    }
    console.log('oscillator running:', await rtc.oscillatorRunning());

    // --- The running clock ---
    for (let i = 0; i < 10; i++) {
        console.log(fmt(await rtc.getDatetime()));                                 // Read date/time, () → object
        await sleep(1000);
    }

    // --- Two alarms through the interrupt callback ---
    // Alarm 0 at the next full minute (minutes match), alarm 1 at the next second.
    const t = await rtc.getDatetime();
    await rtc.setAlarm(0, { minute: (t.minute + 1) % 60, match: 'minutes' });     // Program alarm, (index, {minute, match}) → None
    await rtc.setAlarm(1, { second: (t.second + 1) % 60, match: 'seconds' });     // Program alarm, (index, {second, match}) → None
    console.log('alarm 0:', await rtc.getAlarm(0));                                // Decode alarm, (index) → object
    const both = MCP7940NFull.SOURCE_ALARM0 | MCP7940NFull.SOURCE_ALARM1;
    let seen = 0;
    await rtc.onInterrupt((flags) => { seen |= flags; });                          // Subscribe, (callback) → None
    await rtc.enableInterrupt(both);                                               // ALMxEN = 1, SQWEN = 0, (source) → None
    const alarmStart = Date.now();
    while (seen !== both && Date.now() - alarmStart < 65000) {
        await sleep(500);
    }
    console.log('alarm 0 fired:', (seen & MCP7940NFull.SOURCE_ALARM0) !== 0,
        'alarm 1 fired:', (seen & MCP7940NFull.SOURCE_ALARM1) !== 0);
    await rtc.offInterrupt();                                                      // Unsubscribe, () → None
    await rtc.disableInterrupt(both);                                              // ALMxEN = 0, (source) → None

    // --- Battery-backed SRAM: a counter that survives VCC loss ---
    const count = ((await rtc.readSram(0, 1))[0] + 1) & 0xFF;                      // Read SRAM, (address, length) → Buffer
    await rtc.writeSram(0, [count]);                                               // Write SRAM, (address, data) → None
    console.log('SRAM counter:', (await rtc.readSram(0, 1))[0]);

    // --- Digital trimming ---
    await rtc.setTrim(10.0);                                                       // +10 ppm (add clocks), (ppm, coarse=false) → None
    console.log(`trim: ${(await rtc.getTrim()).toFixed(2)} ppm`);                  // Read trim, () → number

    await connection.close();
})();
