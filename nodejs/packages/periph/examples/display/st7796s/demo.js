// ST7796S demo — test card and motion on a 320 x 480 panel (Node.js, Raspberry Pi).
// Colour bars, ramps and a one-pixel frame with both diagonals show whether colours and
// orientation are right (the L mark belongs top-left); then partial redraw, hardware scrolling and all four rotations.
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RES=GPIO17, BL=GPIO24.
'use strict';
const { Default } = require('opengpio');
const { DisplayConnection } = require('../../../src/connection/display');
const { GpioOutputPin } = require('../../../src/connection/output_pin');
const { ST7796SFull, BLACK, WHITE, RED, GREEN, BLUE, YELLOW, CYAN, MAGENTA, color565 } = require('../../../src/chips/display/st7796s');

const dc   = new GpioOutputPin(Default.output({ chip: 0, line: 25 }));   // Create D/C# pin, (chip, line=25) → OutputPin
const res  = new GpioOutputPin(Default.output({ chip: 0, line: 17 }));   // Create RES# pin, (chip, line=17) → OutputPin
const bl   = new GpioOutputPin(Default.output({ chip: 0, line: 24 }));   // Create backlight pin, (chip, line=24) → OutputPin
const connection = new DisplayConnection({ busNumber: 0, deviceNumber: 0, dc, res, bl, maxSpeedHz: 15000000 }); // Create display connection, (busNumber, deviceNumber, dc, res, bl, maxSpeedHz)
const tft = new ST7796SFull(connection);                                // Create ST7796S driver, (connection, {rotation=0, mirrorX=true, invert=false, bgr=true})
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

/** White one-pixel frame, both diagonals and an L mark in the top-left corner. */
async function frame() {
    const right = tft.width - 1;
    const bottom = tft.height - 1;
    await tft.drawRect(0, 0, tft.width, tft.height, WHITE);              // Rectangle outline, (x, y, w, h, color) → Promise<void>
    await tft.drawLine(0, 0, right, bottom, WHITE);                      // Line, (x0, y0, x1, y1, color) → Promise<void>
    await tft.drawLine(0, bottom, right, 0, WHITE);                      // Line, (x0, y0, x1, y1, color) → Promise<void>
    await tft.fillRect(4, 4, 6, 30, RED);                                // Fill rectangle, (x, y, w, h, color) → Promise<void>
    await tft.fillRect(4, 28, 18, 6, RED);                               // Fill rectangle, (x, y, w, h, color) → Promise<void>
}

(async () => {
    await tft.ready();
    const start = Date.now();
    await tft.fill(BLACK);                                               // Fill screen, (color) → Promise<void>
    console.log(`full-screen fill: ${Date.now() - start} ms`);

    // Eight vertical colour bars in the top half
    const bars = [WHITE, YELLOW, CYAN, GREEN, MAGENTA, RED, BLUE, BLACK];
    const bar = Math.floor(tft.width / 8);
    for (const [i, color] of bars.entries()) {
        await tft.fillRect(i * bar, 0, bar, tft.height / 2, color);      // Fill rectangle, (x, y, w, h, color) → Promise<void>
    }

    // Red, green, blue and gray ramps in the bottom half, streamed from a one-row buffer
    const rampHeight = Math.floor(tft.height / 8);
    const row = new Uint16Array(tft.width);
    for (const [band, mask] of [[1, 0, 0], [0, 1, 0], [0, 0, 1], [1, 1, 1]].entries()) {
        for (let x = 0; x < tft.width; x++) {
            const level = Math.floor(x * 255 / (tft.width - 1));
            row[x] = color565(level * mask[0], level * mask[1], level * mask[2]);
        }
        await tft.beginPixels(0, tft.height / 2 + band * rampHeight, tft.width, rampHeight);  // Open memory write, (x, y, w, h) → Promise<void>
        for (let i = 0; i < rampHeight; i++) await tft.writePixels(row); // Append pixels, (data) → Promise<void>
        await tft.endPixels();                                           // Close memory write, () → Promise<void>
    }
    await frame();
    await sleep(2000);

    // Bouncing 32 x 32 square: only its old position is erased
    const size = 32;
    let x = 1, y = 1, dx = 3, dy = 2;
    for (let step = 0; step < 200; step++) {
        const [oldX, oldY] = [x, y];
        if (x + dx < 0 || x + dx > tft.width - size) dx = -dx;
        if (y + dy < 0 || y + dy > tft.height - size) dy = -dy;
        x += dx;
        y += dy;
        await tft.fillRect(oldX, oldY, size, size, BLACK);               // Fill rectangle, (x, y, w, h, color) → Promise<void>
        await tft.fillRect(x, y, size, size, YELLOW);                    // Fill rectangle, (x, y, w, h, color) → Promise<void>
        await sleep(10);
    }

    // Scroll the whole picture once around in hardware
    await tft.setScrollArea(0, 0);                                       // Scroll areas, (top=0, bottom=0) → Promise<void>
    for (let offset = 0; offset <= tft.height; offset++) {
        await tft.scroll(offset);                                        // Scroll, (offset) → Promise<void>
        await sleep(8);
    }
    await tft.scrollOff();                                               // Leave scroll mode, () → Promise<void>

    // All four orientations, each with the frame and the corner mark at the logical origin
    for (let rotation = 0; rotation < 4; rotation++) {
        await tft.setRotation(rotation);                                 // Orientation, (rotation 0..3) → Promise<void>
        await tft.fill(BLACK);                                           // Fill screen, (color) → Promise<void>
        await frame();
        await sleep(1500);
    }

    await tft.sleep();                                                   // Sleep, () → Promise<void>
    connection.close();
    process.exit(0);
})().catch((e) => { console.error(e); process.exit(1); });
