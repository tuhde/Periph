'use strict';

const { I2CConnection } = require('periph/src/connection/i2c');
const { MCP7940NFull } = require('periph/src/chips/rtc/mcp7940n');

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, MCP7940NFull.I2C_ADDRESS);
    const rtc = new MCP7940NFull(connection);                                        // Create MCP7940N Full driver, (connection)
    await rtc.init();                                                              // Confirm the chip answers, () → None
                                                                                   // reads RTCSEC/RTCWKDAY; no writes

    const failed = await rtc.powerFailed();                                        // Read PWRFAIL, () → boolean
    const stamps = await rtc.readPowerFailTimes();                                 // Read time-stamps, () → {powerDown, powerUp}
                                                                                   // each {month, day, hour, minute}
    await rtc.clearPowerFail();                                                    // PWRFAIL = 0, () → None
                                                                                   // also resets the time-stamps

    await rtc.setDatetime(2027, 1, 1, 5, 12, 0, 0);                                // Write date/time, (year, month, day, weekday, hour, minute, second) → None
                                                                                   // 24-hour mode, ST = 1; weekday 0 = Sunday; clears PWRFAIL
    const dt = await rtc.getDatetime();                                            // Read date/time, () → {year, month, day, weekday, hour, minute, second}
    const leap = await rtc.isLeapYear();                                           // Read LPYR, () → boolean

    await rtc.enableBattery(true);                                                 // VBATEN, (on) → None
                                                                                   // without it the clock stops when VCC fails
    await rtc.stopOscillator();                                                    // ST = 0, () → None
    await rtc.startOscillator();                                                   // ST = 1, () → None
    const running = await rtc.oscillatorRunning();                                 // Read OSCRUN, () → boolean

    await rtc.setAlarm(0, { second: 30, minute: 0, hour: 12, weekday: 5, date: 1, month: 1 });  // Program alarm, (index, {second, minute, hour, weekday, date, month, match='all', activeHigh=false}) → None
                                                                                   // clears ALMxIF and sets ALMxEN; fields of match are required
    await rtc.setAlarm(1, { minute: 15, match: 'minutes', activeHigh: true });     // match: seconds/minutes/hours/weekday/date/all
                                                                                   // ALMPOL is shared by both alarms
    const alarm0 = await rtc.getAlarm(0);                                          // Decode alarm, (index) → object
    const flag = await rtc.alarmFlag(0);                                           // Read ALMxIF, (index) → boolean
    await rtc.clearAlarmFlag(0);                                                   // ALMxIF = 0, (index) → None
    await rtc.disableAlarm(1);                                                     // ALMxEN = 0, (index) → None

    await rtc.setSquareWave(1);                                                    // MFP square wave, (frequencyHz: 1/4096/8192/32768/64/null) → None
                                                                                   // clears both alarm enables; 64 = coarse-trim output
    await rtc.setSquareWave(null);                                                 // SQWEN = 0
    await rtc.disableAlarm(0);
    await rtc.setOutput(true);                                                     // MFP general-purpose output, (level) → None
                                                                                   // only with SQWEN = 0 and both alarms off

    await rtc.setTrim(10.0);                                                       // Digital trim, (ppm, coarse=false) → None
                                                                                   // ≈ 1.017 ppm per step, ±129 ppm; positive = add clocks
    const trim = await rtc.getTrim();                                              // Read trim, () → number ppm
    await rtc.useExternalClock(false);                                             // EXTOSC, (on) → None

    await rtc.writeSram(0, Buffer.from('Periph'));                                 // Write SRAM, (address: 0..63, data) → None
    const sram = await rtc.readSram(0, 6);                                         // Read SRAM, (address, length) → Buffer

    await rtc.onInterrupt((flags) => console.log(`alarm flags=0x${flags.toString(16)}`));  // Subscribe, (callback) → None
                                                                                   // MFP edge per ALMPOL, else 1 s polling
    const both = MCP7940NFull.SOURCE_ALARM0 | MCP7940NFull.SOURCE_ALARM1;
    await rtc.enableInterrupt(both);                                               // ALMxEN = 1, SQWEN = 0, (source) → None
    const flags = await rtc.pollInterrupt();                                       // Read and clear alarm flags, () → number
    await rtc.disableInterrupt(both);                                              // ALMxEN = 0, (source) → None
    await rtc.offInterrupt();                                                      // Unsubscribe, () → None

    console.log('power failed', failed, stamps);
    console.log('datetime', dt, 'leap', leap, 'running', running, 'alarm0', alarm0, 'flag', flag);
    console.log(`trim ${trim.toFixed(2)} ppm`, 'sram', sram.toString(), `flags 0x${flags.toString(16)}`);

    await connection.close();
})();
