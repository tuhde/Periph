// PCD8544 demo example: 84 x 48 Nokia 5110 LCD module on a Raspberry Pi (Node.js).
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CE=GPIO8 (CE0), DC=GPIO25, RST=GPIO17.
// Demo: bouncing ball, contrast sweep, inversion and power-down.
'use strict';
const { Default } = require('opengpio');
const { DisplayConnection } = require('../../../src/connection/display');
const { GpioOutputPin } = require('../../../src/connection/output_pin');
const { PCD8544Full } = require('../../../src/chips/display/pcd8544');

const dc = new GpioOutputPin(Default.output({ chip: 0, line: 25 }));     // Create D/C pin, (chip, line=25) → OutputPin
const res = new GpioOutputPin(Default.output({ chip: 0, line: 17 }));    // Create RES pin, (chip, line=17) → OutputPin
const connection = new DisplayConnection({ busNumber: 0, deviceNumber: 0, dc, res, maxSpeedHz: 4000000 }); // Create display connection, (busNumber, deviceNumber, dc, res, maxSpeedHz)
const lcd = new PCD8544Full(connection);                                 // Create PCD8544 driver, (connection, contrast=60 0..90, bias=3 0..7, tempCoefficient=0 0..3)

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

(async () => {
    await lcd.ready();
    // --- Bounce a ball inside a border for 10 s at about 5 frames per second ---
    // This LCD responds slowly, so a higher frame rate would only smear the ball.
    lcd.clear();                                                         // Clear framebuffer, () → void
    lcd.drawRect(0, 0, 84, 48);                                          // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
    let bx = 10, by = 8, dx = 3, dy = 2;
    for (let frame = 0; frame < 50; frame++) {
        lcd.drawRect(bx, by, 4, 4, false, true);                         // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
        if (bx + dx < 1 || bx + dx > 79) dx = -dx;
        if (by + dy < 1 || by + dy > 43) dy = -dy;
        bx += dx;
        by += dy;
        lcd.drawRect(bx, by, 4, 4, true, true);                          // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
        await lcd.show();                                                // Send framebuffer to the display, () → Promise<void>
        await sleep(200);
    }

    // --- Sweep the contrast 10 steps below to 10 steps above the start value and back ---
    const start = 60;
    for (let i = 0; i <= 40; i++) {
        const offset = i <= 10 ? -i : i <= 30 ? i - 20 : 40 - i;
        await lcd.setContrast(Math.max(0, Math.min(90, start + offset))); // Set LCD voltage VOP, (value 0..90) → Promise<void>
        await sleep(150);
    }

    // --- Invert twice, then power down with a blank RAM ---
    for (let i = 0; i < 2; i++) {
        await lcd.setInvert(true);                                       // Invert display, (on) → Promise<void>
        await sleep(400);
        await lcd.setInvert(false);                                      // Invert display, (on) → Promise<void>
        await sleep(400);
    }
    await lcd.sleep();                                                   // Enter power-down, () → Promise<void>
    connection.close();
    process.exit(0);
})().catch((e) => { console.error(e); process.exit(1); });
