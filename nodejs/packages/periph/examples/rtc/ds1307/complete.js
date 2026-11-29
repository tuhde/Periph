'use strict';

const { I2CConnection } = require('periph/src/connection/i2c');
const { DS1307Full } = require('periph/src/chips/rtc/ds1307');

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, 0x68);
    const rtc = new DS1307Full(connection);                                        // Create DS1307 Full driver, (connection)
    await rtc.init();                                                              // Confirm presence, () → None
                                                                                   // reads SECONDS once, no writes

    await rtc.setDatetime(2026, 11, 29, 7, 14, 30, 0);                             // Set the calendar clock, (year 2000–2099, month, day, weekday 1=Mon…7=Sun, hour, minute, second) → None
                                                                                   // one 7-byte write; CH = 0 starts the oscillator, 24-hour mode
    const dt = await rtc.getDatetime();                                            // Read the calendar clock, () → {year, month, day, weekday, hour, minute, second}
                                                                                   // one burst read of 0x00–0x06; hour is always 0–23
    const running = await rtc.isRunning();                                         // Query oscillator, () → bool
                                                                                   // true when SECONDS.CH = 0
    const ok = await rtc.valid();                                                  // Query time validity, () → bool
                                                                                   // false after a first power-up or a lost backup cell
    await rtc.halt();                                                              // Stop the oscillator, () → None
                                                                                   // CH = 1: minimises the backup current
    await rtc.start();                                                             // Start the oscillator, () → None
                                                                                   // CH = 0, the seconds value is kept

    await rtc.setTime(9, 5, 0);                                                    // Set the time, (hour 0–23, minute, second) → None
                                                                                   // keeps CH and the current 12/24-hour mode
    const time = await rtc.getTime();                                              // Read the time, () → {hour, minute, second}
    await rtc.setDate(2026, 11, 30, 1);                                            // Set the date, (year, month, day, weekday 1=Mon…7=Sun) → None
    const date = await rtc.getDate();                                              // Read the date, () → {year, month, day, weekday}

    await rtc.setHourMode(true);                                                   // Select 12/24-hour mode, (hour12) → None
                                                                                   // re-enters the current hour in the new format
    await rtc.setHourMode(false);                                                  // Back to 24-hour mode, (hour12) → None

    await rtc.setSquareWave(1);                                                    // Enable square wave, (frequencyHz 1|4096|8192|32768|null) → None
                                                                                   // SQWE = 1; open-drain SQW/OUT needs a pull-up
    await rtc.setSquareWave(null);                                                 // Disable square wave, (null) → None
                                                                                   // SQWE = 0, the pin follows OUT
    await rtc.setOutput(true);                                                     // Drive SQW/OUT as a level, (level) → None
                                                                                   // SQWE = 0, OUT = 1: open drain released
    const control = await rtc.getControl();                                        // Read CONTROL, () → int
                                                                                   // OUT bit 7, SQWE bit 4, RS bits 1:0

    await rtc.writeRam(0, Buffer.from('Periph'));                                  // Write battery-backed RAM, (address 0–55, data) → None
                                                                                   // starts at register 0x08 + address, no wrap past 55
    const data = await rtc.readRam(0, 6);                                          // Read battery-backed RAM, (address 0–55, length) → Buffer

    console.log(dt, `running=${running} valid=${ok}`);
    console.log(time, date);
    console.log(`CONTROL=0x${control.toString(16).padStart(2, '0')}`, data.toString());

    await connection.close();
})();
