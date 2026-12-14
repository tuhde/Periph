// ST7565 demo example: 128 x 64 monochrome LCD (EA DOGM128 or similar) on a Raspberry Pi (Node.js).
// Wiring: SI=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS1B=GPIO8 (CE0), A0=GPIO25, RSTB=GPIO17.
// Demo: bouncing ball, contrast sweep, inversion, rotation, scroll and power save.
'use strict';
const { Default } = require('opengpio');
const { DisplayConnection } = require('../../../src/connection/display');
const { GpioOutputPin } = require('../../../src/connection/output_pin');
const { ST7565Full } = require('../../../src/chips/display/st7565');

const dc = new GpioOutputPin(Default.output({ chip: 0, line: 25 }));     // Create A0 (D/C) pin, (chip, line=25) → OutputPin
const res = new GpioOutputPin(Default.output({ chip: 0, line: 17 }));    // Create RSTB pin, (chip, line=17) → OutputPin
const connection = new DisplayConnection({ busNumber: 0, deviceNumber: 0, dc, res, maxSpeedHz: 4000000 }); // Create display connection, (busNumber, deviceNumber, dc, res, maxSpeedHz)
const lcd = new ST7565Full(connection);                               // Create ST7565 driver, (connection, width=128, height=64, columnOffset=4, bias=9,
                                                                         // regulationRatio=6.5, contrast=22, booster=4, segReverse=false, comReverse=true)
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    await lcd.ready();
    // --- Bounce a ball inside a border for 10 s at about 10 frames per second ---
    // LCDs respond slowly, so a higher frame rate would only smear the ball.
    lcd.clear();                                                         // Clear framebuffer, () → void
    lcd.drawRect(0, 0, 128, 64);                                         // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
    let bx = 20, by = 12, dx = 3, dy = 2;
    for (let frame = 0; frame < 100; frame++) {
        lcd.drawRect(bx, by, 6, 6, false, true);                         // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
        if (bx + dx < 1 || bx + dx > 121) dx = -dx;
        if (by + dy < 1 || by + dy > 57) dy = -dy;
        bx += dx;
        by += dy;
        lcd.drawRect(bx, by, 6, 6, true, true);                          // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
        await lcd.show();                                                // Send framebuffer to the display, () → Promise<void>
        await sleep(100);
    }

    // --- Sweep the contrast 16 steps below and above the start value and back ---
    const start = 22;
    for (let i = 0; i <= 64; i++) {
        const offset = i <= 16 ? -i : i <= 48 ? i - 32 : 64 - i;
        await lcd.setContrast(Math.max(0, Math.min(63, start + offset))); // Set electronic volume, (value 0..63) → Promise<void>
        await sleep(80);
    }

    // --- Invert twice, rotate by 180° and back ---
    for (let i = 0; i < 2; i++) {
        await lcd.setInvert(true);                                       // Invert display, (on) → Promise<void>
        await sleep(400);
        await lcd.setInvert(false);                                      // Invert display, (on) → Promise<void>
        await sleep(400);
    }
    await lcd.setFlip(true, true);                                       // Mirror display, (horizontal, vertical) → Promise<void>
    await sleep(1500);
    await lcd.setFlip(false, false);                                     // Mirror display, (horizontal, vertical) → Promise<void>
    await sleep(1500);

    // --- Hardware scroll, then power save ---
    // The start line moves the picture inside the controller, no data is sent again.
    for (let step = 0; step < 128; step++) {
        await lcd.setStartLine(step < 64 ? step : 127 - step);           // Scroll the image up, (line 0..63) → Promise<void>
        await sleep(30);
    }
    await lcd.sleep();                                                   // Enter power save, () → Promise<void>
    connection.close();
    process.exit(0);
})().catch((e) => { console.error(e); process.exit(1); });
