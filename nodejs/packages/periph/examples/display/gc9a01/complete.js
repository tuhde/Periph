// GC9A01 complete example: every Full method on a round 240 x 240 TFT module (Node.js, Raspberry Pi).
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RES=GPIO17, BL=GPIO24.
'use strict';
const { Default } = require('opengpio');
const { DisplayConnection } = require('../../../src/connection/display');
const { GpioOutputPin } = require('../../../src/connection/output_pin');
const { GC9A01Full, BLACK, WHITE, RED, GREEN, BLUE, YELLOW, CYAN, MAGENTA, color565 } = require('../../../src/chips/display/gc9a01');

const dc   = new GpioOutputPin(Default.output({ chip: 0, line: 25 }));   // Create D/C# pin, (chip, line=25) → OutputPin
const res  = new GpioOutputPin(Default.output({ chip: 0, line: 17 }));   // Create RES# pin, (chip, line=17) → OutputPin
const bl   = new GpioOutputPin(Default.output({ chip: 0, line: 24 }));   // Create backlight pin, (chip, line=24) → OutputPin
const connection = new DisplayConnection({ busNumber: 0, deviceNumber: 0, dc, res, bl, maxSpeedHz: 10000000 }); // Create display connection, (busNumber, deviceNumber, dc, res, bl, maxSpeedHz)
const tft = new GC9A01Full(connection);                                 // Create GC9A01 driver, (connection, {rotation=0, mirrorX=true, invert=true, bgr=true})
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    await tft.ready();
    console.log(tft.width, tft.height);                                  // Logical size, → number
    await tft.fill(BLACK);                                               // Fill screen, (color) → Promise<void>
    await tft.fillRect(60, 40, 60, 40, RED);                             // Fill rectangle, (x, y, w, h, color) → Promise<void>
                                                                         // clipped to the screen; fully off screen sends nothing
    await tft.drawPixel(120, 30, WHITE);                                 // Set one pixel, (x, y, color) → Promise<void>
    await tft.drawHline(20, 90, 200, YELLOW);                             // Horizontal line, (x, y, length, color) → Promise<void>
    await tft.drawVline(120, 20, 200, CYAN);                             // Vertical line, (x, y, length, color) → Promise<void>
    await tft.drawLine(40, 40, 199, 199, GREEN);                         // Line, (x0, y0, x1, y1, color) → Promise<void>
                                                                         // Bresenham, straight runs are sent as one window
    await tft.drawRect(80, 80, 80, 60, MAGENTA);                         // Rectangle, (x, y, w, h, color, fill=false) → Promise<void>
    await tft.drawRect(90, 90, 60, 40, color565(255, 128, 0), true);     // Filled rectangle, (x, y, w, h, color, fill=false) → Promise<void>
                                                                         // color565 packs (r, g, b) → RGB565
    const sprite = Uint16Array.from({ length: 256 }, (_, i) => ((Math.floor(i / 16) + (i % 16)) & 1 ? WHITE : BLUE));
    await tft.blit(60, 170, 16, 16, sprite);                             // Copy bitmap, (x, y, w, h, data) → Promise<void>
                                                                         // big-endian Buffer or Uint16Array

    const row = Uint16Array.from({ length: 120 }, (_, x) => color565(x * 2, x * 2, x * 2));
    await tft.beginPixels(60, 190, 120, 16);                             // Open memory write, (x, y, w, h) → Promise<void>
                                                                         // window must lie inside the screen
    for (let i = 0; i < 16; i++) await tft.writePixels(row);             // Append pixels, (data) → Promise<void>
    await tft.endPixels();                                               // Close memory write, () → Promise<void>
    await sleep(2000);

    await tft.setRotation(1);                                            // Orientation, (rotation 0..3) → Promise<void>
                                                                         // MADCTL; the screen is not redrawn
    await tft.fillRect(0, 0, 40, 20, RED);                               // Fill rectangle, (x, y, w, h, color) → Promise<void>
    await tft.setRotation(0);                                            // Orientation, (rotation 0..3) → Promise<void>
    await tft.setColorOrder(false);                                      // Colour order, (bgr) → Promise<void>
    await sleep(1000);
    await tft.setColorOrder(true);                                       // Colour order, (bgr) → Promise<void>
    await tft.setInversion(false);                                       // Inversion, (on) → Promise<void>
    await sleep(1000);
    await tft.setInversion(true);                                        // Inversion, (on) → Promise<void>

    await tft.setScrollArea(20, 20);                                     // Scroll areas, (top=0, bottom=0) → Promise<void>
                                                                         // fixed rows at top and bottom; rotation 0 only
    for (let offset = 0; offset <= 200; offset += 4) {
        await tft.scroll(offset);                                        // Scroll, (offset) → Promise<void>
        await sleep(10);
    }
    await tft.scrollOff();                                               // Leave scroll mode, () → Promise<void>

    await tft.setPartialArea(60, 179);                                   // Partial area, (firstRow, lastRow) → Promise<void>
    await sleep(1000);
    await tft.partialOff();                                              // Normal mode, () → Promise<void>
    await tft.setIdle(true);                                             // Idle mode (8 colours), (on) → Promise<void>
    await sleep(1000);
    await tft.setIdle(false);                                            // Idle mode (8 colours), (on) → Promise<void>
    await tft.setTearing(true, false);                                   // TE output, (on, hblank=false) → Promise<void>
    await tft.setTearing(false);                                         // TE output, (on, hblank=false) → Promise<void>
    try {
        await tft.setGammaCurve(1);                                      // Gamma curve, (curve) → Promise<void>
    } catch (e) {                                                        // not supported: the GC9A01 has no gamma curves
        console.log(e.message);
    }

    await tft.setBrightness(128);                                        // Display brightness, (value 0..255) → Promise<void>
                                                                         // only visible if the backlight is driven from LEDPWM
    await tft.setDotInversion(2);                                        // Drive inversion, (dots 0, 1, 2, 4, 8) → Promise<void>
    await tft.setDotInversion(4);                                        // Drive inversion, (dots 0, 1, 2, 4, 8) → Promise<void>
    await tft.setPowerControl(19, 19, 34);                               // Grayscale voltages, (vreg1a 0..127, vreg1b 0..127, vrh 0..63) → Promise<void>
    const positive = [0x45, 0x09, 0x08, 0x08, 0x26, 0x2A, 0x43, 0x70, 0x72, 0x36, 0x37, 0x6F];
    const negative = [0x45, 0x09, 0x08, 0x08, 0x26, 0x2A, 0x43, 0x70, 0x72, 0x36, 0x37, 0x6F];
    await tft.setGammaTable(positive, negative);                         // Gamma tables, (positive 12 B, negative 12 B) → Promise<void>

    try {
        console.log(await tft.readId());                                 // Read ID bytes, () → Promise<number[]>
                                                                         // needs a half-duplex wire mode
    } catch (e) {
        console.log(e.message);
    }

    await tft.displayOff();                                              // Blank display, () → Promise<void>
    await tft.displayOn();                                               // Show display, () → Promise<void>
    await tft.setBacklight(false);                                       // Backlight, (on) → Promise<void>
    await tft.setBacklight(true);                                        // Backlight, (on) → Promise<void>
    await tft.sendCommand(0x13);                                         // Raw command, (command, params=[]) → Promise<void>
    await tft.sleep();                                                   // Sleep, () → Promise<void>
    await sleep(1000);
    await tft.wake();                                                    // Wake, () → Promise<void>
    connection.close();
    process.exit(0);
})().catch((e) => { console.error(e); process.exit(1); });
