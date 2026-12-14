// GC9A01 demo — analogue gauge on a round 240 x 240 panel (Node.js, Raspberry Pi).
// Three colour bands, tick marks every 6 degrees and a needle that sweeps over 270 degrees,
// erasing only its old line. The L mark belongs left of the top centre (on the right means a
// wrong mirror_x). The face is redrawn in all four rotations.
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RES=GPIO17, BL=GPIO24.
'use strict';
const { Default } = require('opengpio');
const { DisplayConnection } = require('../../../src/connection/display');
const { GpioOutputPin } = require('../../../src/connection/output_pin');
const { GC9A01Full, BLACK, WHITE, RED, GREEN, YELLOW, CYAN } = require('../../../src/chips/display/gc9a01');

const dc   = new GpioOutputPin(Default.output({ chip: 0, line: 25 }));   // Create D/C# pin, (chip, line=25) → OutputPin
const res  = new GpioOutputPin(Default.output({ chip: 0, line: 17 }));   // Create RES# pin, (chip, line=17) → OutputPin
const bl   = new GpioOutputPin(Default.output({ chip: 0, line: 24 }));   // Create backlight pin, (chip, line=24) → OutputPin
const connection = new DisplayConnection({ busNumber: 0, deviceNumber: 0, dc, res, bl, maxSpeedHz: 10000000 }); // Create display connection, (busNumber, deviceNumber, dc, res, bl, maxSpeedHz)
const tft = new GC9A01Full(connection);                                // Create GC9A01 driver, (connection, {rotation=0, mirrorX=true, invert=true, bgr=true})
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

// sin(0), sin(3), ... sin(90 degrees), scaled by 1000
const SIN = [0, 52, 105, 156, 208, 259, 309, 358, 407, 454, 500, 545, 588, 629, 669, 707,
    743, 777, 809, 839, 866, 891, 914, 934, 951, 966, 978, 988, 995, 999, 1000];

/** 1000 * sin(deg) for multiples of 3 degrees. */
function sin1000(deg) {
    let d = deg % 360;
    let sign = 1;
    if (d >= 180) { d -= 180; sign = -1; }
    if (d > 90) d = 180 - d;
    return sign * SIN[d / 3];
}

/** Screen position `radius` pixels from the centre, clockwise from 12 o'clock. */
function point(deg, radius) {
    return [120 + Math.trunc(radius * sin1000(deg) / 1000), 120 - Math.trunc(radius * sin1000(deg + 90) / 1000)];
}

/** Filled circle around the centre, one rectangle per row. */
async function disc(radius, color) {
    let x = radius;
    for (let dy = 0; dy <= radius; dy++) {
        while (x * x + dy * dy > radius * radius) x--;
        await tft.fillRect(120 - x, 120 - dy, 2 * x + 1, 1, color);      // Fill rectangle, (x, y, w, h, color) → Promise<void>
        await tft.fillRect(120 - x, 120 + dy, 2 * x + 1, 1, color);      // Fill rectangle, (x, y, w, h, color) → Promise<void>
    }
}

/** Colour bands, ticks and the L mark. */
async function face() {
    await disc(119, RED);
    await disc(112, YELLOW);
    await disc(105, GREEN);
    await disc(98, BLACK);
    for (let deg = 0; deg < 360; deg += 6) {
        const [x0, y0] = point(deg, deg % 30 === 0 ? 82 : 90);
        const [x1, y1] = point(deg, 96);
        await tft.drawLine(x0, y0, x1, y1, WHITE);                       // Line, (x0, y0, x1, y1, color) → Promise<void>
    }
    await tft.fillRect(92, 44, 4, 20, CYAN);                             // Fill rectangle, (x, y, w, h, color) → Promise<void>
    await tft.fillRect(92, 60, 12, 4, CYAN);                             // Fill rectangle, (x, y, w, h, color) → Promise<void>
}

(async () => {
    await tft.ready();
    const start = Date.now();
    await tft.fill(BLACK);                                               // Fill screen, (color) → Promise<void>
    console.log(`full-screen fill: ${Date.now() - start} ms`);

    for (let rotation = 0; rotation < 4; rotation++) {
        await tft.setRotation(rotation);                                 // Orientation, (rotation 0..3) → Promise<void>
        await face();
        let old = [120, 120];
        // 0 % is at -135 degrees from 12 o'clock, 100 % at +135 degrees
        for (let i = 0; i <= 180; i++) {
            const [x, y] = point(225 + 3 * (i <= 90 ? i : 180 - i), 54);
            await tft.drawLine(120, 120, old[0], old[1], BLACK);         // Line, (x0, y0, x1, y1, color) → Promise<void>
            await tft.drawLine(120, 120, x, y, WHITE);                   // Line, (x0, y0, x1, y1, color) → Promise<void>
            old = [x, y];
            await disc(6, RED);
            await sleep(10);
        }
        await sleep(1000);
    }

    await tft.sleep();                                                   // Sleep, () → Promise<void>
    connection.close();
    process.exit(0);
})().catch((e) => { console.error(e); process.exit(1); });
