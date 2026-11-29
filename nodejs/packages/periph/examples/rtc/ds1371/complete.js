'use strict';

const { I2CConnection } = require('periph/src/connection/i2c');
const { DS1371Full } = require('periph/src/chips/rtc/ds1371');

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, DS1371Full.I2C_ADDRESS);
    const rtc = new DS1371Full(connection);                                        // Create DS1371 Full driver, (connection)
    await rtc.init();                                                              // Confirm device presence, () → None

    await rtc.setSeconds(1798761600);                                              // Write 32-bit counter, (seconds) → None
                                                                                   // one 4-byte write; resets the divider chain and clears OSF
    const seconds = await rtc.getSeconds();                                        // Read 32-bit counter, () → number s
    await rtc.setDatetime(2027, 1, 1, 5, 12, 0, 0);                                // Write UTC date/time, (year, month, day, weekday, hour, minute, second) → None
                                                                                   // converted to Unix seconds; weekday is only range-checked
    const dt = await rtc.getDatetime();                                            // Read UTC date/time, () → {year, month, day, weekday, hour, minute, second}

    const stopped = await rtc.oscillatorStopped();                                 // Read oscillator stop flag, () → boolean
    await rtc.clearOscillatorFlag();                                               // Clear OSF, () → None
    await rtc.stopOscillator();                                                    // Stop oscillator (EOSC = 1), () → None
                                                                                   // low-power standby; the counter halts and OSF is set
    await rtc.startOscillator();                                                   // Start oscillator (EOSC = 0), () → None
    const control = await rtc.getControl();                                        // Read CONTROL, () → number

    await rtc.setSquareWave(1);                                                    // Square wave on SQW/INT, (frequencyHz: 1/4096/8192/32768/null) → None
                                                                                   // INTCN = 0; null selects interrupt mode with AIE = 0 (pin idle)

    await rtc.disableAlarm();                                                      // Disable counter (WACE = AIE = 0), () → None
    await rtc.writeRam([0x12, 0x34, 0x56]);                                        // Write the 3 counter bytes as RAM, (data: 3 bytes) → None
    const ram = await rtc.readRam();                                               // Read the 3 counter bytes as RAM, () → Buffer

    await rtc.setAlarm(5, true);                                                   // Periodic alarm, (seconds: 1..16777215, enableInterrupt = true) → None
                                                                                   // AF is set every 5 s; SQW/INT low until AF is cleared
    const flag = await rtc.alarmFlag();                                            // Read AF, () → boolean
    await rtc.clearAlarmFlag();                                                    // Clear AF, () → None

    await rtc.setWatchdog(2048);                                                   // Arm watchdog, (ticks: 1..16777215) → None
                                                                                   // timeout = ticks / 4096 s = 0.5 s; WDS must be low
    await rtc.feedWatchdog();                                                      // Reload watchdog, () → None
    const ticks = await rtc.getWatchdog();                                         // Read counter seed, () → number
                                                                                   // reading the counter also reloads the watchdog

    await rtc.onInterrupt((status) => console.log(`alarm status=0x${status.toString(16)}`));  // Subscribe to interrupts, (callback) → None
                                                                                   // callback gets the pre-clear STATUS byte when AF was set
    await rtc.enableInterrupt(DS1371Full.SOURCE_ALARM);                            // Alarm/watchdog mode + INTCN/AIE/WACE, (source) → None
    const status = await rtc.pollInterrupt();                                      // Read STATUS and clear AF, () → number
    await rtc.disableInterrupt(DS1371Full.SOURCE_ALARM);                           // Clear AIE, WACE and INTCN, (source) → None
    await rtc.offInterrupt();                                                      // Unsubscribe, () → None

    console.log({ seconds, dt, stopped, control, ram, flag, ticks, status });
    await connection.close();
})();
