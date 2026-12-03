'use strict';
// Demo for the PCF8566 — digital clock.
//
// Shows HH.MM.SS on six 7-segment digits once per second, switches to 1 Hz
// blinking after a simulated "set" press, demonstrates alternate-bank
// blinking in static mode and finishes with power-saving, disable and clear.

const { I2CConnection } = require('periph/src/connection/i2c');
const { PCF8566Full } = require('periph/src/chips/display/pcf8566');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, PCF8566Full.I2C_ADDRESS);
    const SEG = PCF8566Full.SEVEN_SEG;
    const lcd = new PCF8566Full(connection);                                       // Create PCF8566 driver, (connection)
    await lcd.init();                                                              // Initialise, () → void

    async function showTime() {
        const now = new Date();
        const parts = [now.getHours(), now.getMinutes(), now.getSeconds()];
        const digits = parts.flatMap((v) => [Math.floor(v / 10), v % 10]);
        const data = digits.map((d, i) => SEG[d] | ((i === 1 || i === 3) ? PCF8566Full.SEG_DP : 0));
        await lcd.writeRaw(0, data);                                               // Write raw display data, (address 0–23, data) → void
        console.log(parts.map((v) => String(v).padStart(2, '0')).join('.'));
    }

    // --- Clock: HH.MM.SS once per second ---
    // Six digits in 1:4 mode take one byte each (two RAM columns per digit), so
    // one writeRaw() from address 0 updates the whole time in one transaction.
    for (let i = 0; i < 10; i++) { await showTime(); await sleep(1000); }

    // --- "Set" pressed: blink at 1 Hz while the time is being set ---
    // The chip blinks by itself; the host keeps updating the RAM as before.
    await lcd.setBlink(PCF8566Full.BLINK_1_HZ);                                    // Set blinking, (frequency 0–3, alternateBank=false) → void
    for (let i = 0; i < 5; i++) { await showTime(); await sleep(1000); }
    await lcd.setBlink(PCF8566Full.BLINK_OFF);                                     // Set blinking, (frequency 0–3, alternateBank=false) → void

    // --- Alternate-bank blinking in static mode ---
    // In static mode only RAM bit 0 drives BP0, so bank 1 (bit 2) is free for a
    // second image; with alternate-bank blinking the chip swaps the two banks
    // at the blink rate. Each byte covers eight segment outputs.
    await lcd.setMode(1, PCF8566Full.BIAS_1_2);                                    // Set drive mode, (backplanes 1–4, bias=0) → void
    console.log('columns per byte:', lcd.columnsPerByte());                       // Columns per data byte, () → number
    await lcd.setBank(0, 0);                                                       // Select RAM banks, (inputBank 0/1, outputBank 0/1) → void
    await lcd.writeRaw(0, [0x55, 0x55, 0x55]);                                     // Write raw display data, (address 0–23, data) → void
    await lcd.setBank(1, 0);                                                       // Select RAM banks, (inputBank 0/1, outputBank 0/1) → void
    await lcd.writeRaw(0, [0xAA, 0xAA, 0xAA]);                                     // Write raw display data, (address 0–23, data) → void
    await lcd.setBlink(PCF8566Full.BLINK_1_HZ, true);                              // Set blinking, (frequency 0–3, alternateBank=false) → void
    await sleep(5000);

    // --- Shut down: power-saving, blank, clear ---
    // Power-saving needs the slower 21–48 kHz clock; then the display is blanked
    // and the RAM cleared, leaving the chip ready for the next start.
    await lcd.setBlink(PCF8566Full.BLINK_OFF);                                     // Set blinking, (frequency 0–3, alternateBank=false) → void
    await lcd.setBank(0, 0);                                                       // Select RAM banks, (inputBank 0/1, outputBank 0/1) → void
    await lcd.setPowerSaving(true);                                                // Set power-saving mode, (on) → void
    await lcd.disable();                                                           // Disable the display, () → void
    await lcd.clear();                                                             // Clear the display RAM, () → void
    console.log('done');
    await connection.close();
})();
