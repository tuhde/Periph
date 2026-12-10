// SSD1351 demo example: a colour test card on a Waveshare 1.5inch RGB OLED, Raspberry Pi (Node.js).
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17 (no BUSY line).
'use strict';
const { Default } = require('opengpio');
const { DisplayConnection } = require('../../../src/connection/display');
const { GpioOutputPin } = require('../../../src/connection/output_pin');
const { SSD1351Full, rgb, BLACK, WHITE, RED, GREEN, BLUE, YELLOW, CYAN, MAGENTA, MODE_INVERSE, MODE_NORMAL } = require('../../../src/chips/display/ssd1351');

const dc   = new GpioOutputPin(Default.output({ chip: 0, line: 25 }));   // Create D/C# pin, (chip, line=25) → OutputPin
const res  = new GpioOutputPin(Default.output({ chip: 0, line: 17 }));   // Create RES# pin, (chip, line=17) → OutputPin
const connection = new DisplayConnection({ busNumber: 0, deviceNumber: 0, dc, res }); // Create display connection, (busNumber, deviceNumber, dc, res, busy=none)
const oled = new SSD1351Full(connection);                                        // Create SSD1351 driver, (connection, width=128, height=128, remap=0x44)
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    await oled.ready();

    // --- Draw the test card into the framebuffer ---
    // Eight 16-pixel colour bars in the top half, a 128-step gray ramp and a 64-step red/green/blue
    // ramp in the bottom half show that all channels and the 5-6-5 depth work; the one-pixel frame
    // shows that the whole 128 x 128 area is addressed.
    const bars = [WHITE, YELLOW, CYAN, GREEN, MAGENTA, RED, BLUE, BLACK];
    oled.clear(BLACK);                                                   // Fill framebuffer, (color=BLACK)
    for (let x = 0; x < 128; x++) {
        oled.drawRect(x, 1, 1, 62, bars[Math.floor(x / 16)], true);      // Filled rectangle, (x, y, w, h, color=WHITE, fill=false)
        const g = Math.round(x * 255 / 127);
        oled.drawRect(x, 66, 1, 20, rgb(g, g, g), true);                 // Filled rectangle, (x, y, w, h, color=WHITE, fill=false)
    }
    for (let x = 0; x < 64; x++) {
        const v = Math.round(x * 255 / 63);
        oled.drawRect(2 * x, 88, 2, 12, rgb(v, 0, 0), true);             // Filled rectangle, (x, y, w, h, color=WHITE, fill=false)
        oled.drawRect(2 * x, 100, 2, 12, rgb(0, v, 0), true);            // Filled rectangle, (x, y, w, h, color=WHITE, fill=false)
        oled.drawRect(2 * x, 112, 2, 14, rgb(0, 0, v), true);            // Filled rectangle, (x, y, w, h, color=WHITE, fill=false)
    }
    oled.drawRect(0, 0, 128, 128, WHITE);                                // Rectangle outline, (x, y, w, h, color=WHITE, fill=false)
    oled.drawLine(0, 0, 127, 127, WHITE);                                // Software line, (x0, y0, x1, y1, color=WHITE)

    // --- Send it once and time the transfer ---
    const t0 = Date.now();
    await oled.show();                                                   // Send framebuffer, () → Promise<void>
    console.log('show() took', Date.now() - t0, 'ms');
    await sleep(2000);

    // --- Fade the master contrast down and back up ---
    for (const n of [...Array(16).keys()].map((i) => 16 - i).concat([...Array(16).keys()].map((i) => i + 1))) {
        await oled.setMasterContrast(n);                                 // Master contrast, (n 1..16) n/16
        await sleep(80);
    }

    // --- Flash the inverse mode twice ---
    for (let i = 0; i < 2; i++) {
        await oled.setDisplayMode(MODE_INVERSE);                         // Display mode, (mode)
        await sleep(400);
        await oled.setDisplayMode(MODE_NORMAL);                          // Display mode, (mode)
        await sleep(400);
    }

    // --- Scroll the test card ---
    // The chip scrolls its own RAM; stopping it rewrites the RAM from the framebuffer.
    await oled.scrollHorizontal(true, 1, 0, 128, 1);                     // Scroll setup, (right, columns, startRow, rows, interval 1..3)
    await oled.scrollStart();                                            // Start scrolling, ()
    await sleep(5000);
    await oled.scrollStop();                                             // Stop scrolling and redraw RAM, ()
    await sleep(1000);

    // --- Power down ---
    await oled.sleep();                                                  // Sleep, (deep=false)
    connection.close();
    process.exit(0);
})().catch((e) => { console.error(e); process.exit(1); });
