'use strict';

const { I2CConnection } = require('periph/src/connection/i2c');
const { MAX31341Full } = require('periph/src/chips/rtc/max31341');

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, MAX31341Full.I2C_ADDRESS);
    const rtc = new MAX31341Full(connection);                                        // Create MAX31341 Full driver, (connection)
    await rtc.init();                                                              // Check revision, start oscillator if needed, () → None
                                                                                   // leaves reset (SWRSTN = 1) and sets OSCONZ = 0 only when needed

    await rtc.setDatetime(2027, 1, 1, 5, 12, 0, 0);                                // Write date/time, (year, month, day, weekday, hour, minute, second) → None
                                                                                   // one burst, then Set_RTC pulse (10 ms); runs one second later
    const dt = await rtc.getDatetime();                                            // Read date/time, () → {year, month, day, weekday, hour, minute, second}
    const rev = await rtc.revision();                                              // Read REVID, () → number

    const stopped = await rtc.oscillatorStopped();                                 // Read and consume OSF, () → boolean
                                                                                   // Int_status_reg clears on read; other flags are kept
    await rtc.stopOscillator();                                                    // OSCONZ = 1, () → None
    await rtc.startOscillator();                                                   // OSCONZ = 0, () → None
    await rtc.softReset();                                                         // SWRSTN 0 → 1, () → None

    await rtc.setAlarm(1, { second: 30, minute: 0, hour: 12 });                    // Program alarm, (index, {second, minute, hour, day, date}) → None
                                                                                   // missing fields are masked; also sets A1IE/A2IE
    await rtc.setAlarm(2, { minute: 0, hour: 7, day: 1 });                         // Alarm 2 has no seconds; day = weekday match, date = day of month
    const alarm1 = await rtc.getAlarm(1);                                          // Decode alarm, (index) → {second, minute, hour, day, date}
    const flag = await rtc.alarmFlag(1);                                           // Read and consume A1F/A2F, (index) → boolean
    await rtc.disableAlarm(2);                                                     // A2IE = 0, (index) → None
    const flags = await rtc.clearFlags();                                          // Read all flags and drop them, () → number

    await rtc.setTimer(32, 16, true);                                              // Countdown, (count: 1..255, frequencyHz: 1024/256/64/16, repeat=false) → None
                                                                                   // TIF every 32 / 16 Hz = 2 s
    await rtc.pauseTimer();                                                        // TPAUSE = 1, () → None
    const count = await rtc.readTimer();                                           // Read Timer_Count, () → number
    await rtc.resumeTimer();                                                       // TPAUSE = 0, () → None
    await rtc.stopTimer();                                                         // TE = 0, () → None

    await rtc.setSquareWave(1);                                                    // Square wave on INTB/CLKOUT, (frequencyHz: 1/4096/8192/32768/null) → None
                                                                                   // null = INTCN 1 (INTB carries interrupts)
    await rtc.setExternalClock(null);                                              // Sync input on INTA/CLKIN, (frequency: 1/50/60/32768/null) → None
                                                                                   // null = internal oscillator

    await rtc.setComparator(2.0, false);                                           // AIN comparator, (thresholdV: 1.3/1.7/2.0/2.2, rising=false) → None
    await rtc.setPowerManagement(null);                                            // AIN = backup supply, (manualBackup: null/true/false) → None
                                                                                   // null = automatic switch-over; analog flag = power fail
    await rtc.setTrickleCharger(null, false);                                      // Trickle charger, (resistorKohm: 3/6/11/null, diode=false) → None
                                                                                   // null = off; only enable with a rechargeable cell on AIN
    await rtc.setDigitalInterruptPolarity(true);                                   // D1 edge, (rising) → None
    await rtc.setTimeout(true);                                                    // I²C bus timeout, (enabled) → None

    await rtc.enterDataRetention();                                                // DATA_RETEN = 1, OSCONZ = 1, () → None
                                                                                   // 5 nA; clock stops, RAM and registers are kept
    await rtc.exitDataRetention();                                                 // DATA_RETEN = 0, OSCONZ = 0, () → None

    await rtc.writeRam(0, Buffer.from('Periph'));                                  // Write RAM, (address: 0..63, data) → None
    const ram = await rtc.readRam(0, 6);                                           // Read RAM, (address, length) → Buffer

    await rtc.onInterrupt((status) => console.log('interrupt status', status));    // Subscribe, (callback) → None
                                                                                   // edge on connection.intPin, else a 5 ms polling timer
    await rtc.enableInterrupt(MAX31341Full.SOURCE_ALARM1 | MAX31341Full.SOURCE_TIMER);  // Int_en bits + INTCN = 1, (source) → None
    const status = await rtc.pollInterrupt();                                      // Read and clear flags, () → number
    await rtc.disableInterrupt(MAX31341Full.SOURCE_ALARM1 | MAX31341Full.SOURCE_TIMER); // Clear Int_en bits, (source) → None
    await rtc.offInterrupt();                                                      // Unsubscribe, () → None

    console.log({ dt, rev, stopped, alarm1, flag, flags, count, ram: ram.toString(), status });
    await connection.close();
})();
