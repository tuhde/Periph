// ILI9341 complete example: every Full method on a 240 x 320 TFT module (Node.js, Raspberry Pi).
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RES=GPIO17, BL=GPIO24.
'use strict';
const { Default } = require('opengpio');
const { DisplayConnection } = require('../../../src/connection/display');
const { GpioOutputPin } = require('../../../src/connection/output_pin');
const { ILI9341Full, BLACK, WHITE, RED, GREEN, BLUE, YELLOW, CYAN, MAGENTA, color565 } = require('../../../src/chips/display/ili9341');

const dc   = new GpioOutputPin(Default.output({ chip: 0, line: 25 }));   // Create D/C# pin, (chip, line=25) → OutputPin
const res  = new GpioOutputPin(Default.output({ chip: 0, line: 17 }));   // Create RES# pin, (chip, line=17) → OutputPin
const bl   = new GpioOutputPin(Default.output({ chip: 0, line: 24 }));   // Create backlight pin, (chip, line=24) → OutputPin
const connection = new DisplayConnection({ busNumber: 0, deviceNumber: 0, dc, res, bl, maxSpeedHz: 10000000 }); // Create display connection, (busNumber, deviceNumber, dc, res, bl, maxSpeedHz)
const tft = new ILI9341Full(connection);                                 // Create ILI9341 driver, (connection, {rotation=0, mirrorX=true, invert=false, bgr=true})
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    await tft.ready();
    console.log(tft.width, tft.height);                                  // Logical size, → number
    await tft.fill(BLACK);                                               // Fill screen, (color) → Promise<void>
    await tft.fillRect(10, 10, 60, 40, RED);                             // Fill rectangle, (x, y, w, h, color) → Promise<void>
                                                                         // clipped to the screen; fully off screen sends nothing
    await tft.drawPixel(5, 5, WHITE);                                    // Set one pixel, (x, y, color) → Promise<void>
    await tft.drawHline(0, 60, 240, YELLOW);                             // Horizontal line, (x, y, length, color) → Promise<void>
    await tft.drawVline(120, 0, 320, CYAN);                              // Vertical line, (x, y, length, color) → Promise<void>
    await tft.drawLine(0, 0, 239, 319, GREEN);                           // Line, (x0, y0, x1, y1, color) → Promise<void>
                                                                         // Bresenham, straight runs are sent as one window
    await tft.drawRect(80, 80, 80, 60, MAGENTA);                         // Rectangle, (x, y, w, h, color, fill=false) → Promise<void>
    await tft.drawRect(90, 90, 60, 40, color565(255, 128, 0), true);     // Filled rectangle, (x, y, w, h, color, fill=false) → Promise<void>
                                                                         // color565 packs (r, g, b) → RGB565
    const sprite = Uint16Array.from({ length: 256 }, (_, i) => ((Math.floor(i / 16) + (i % 16)) & 1 ? WHITE : BLUE));
    await tft.blit(20, 200, 16, 16, sprite);                             // Copy bitmap, (x, y, w, h, data) → Promise<void>
                                                                         // big-endian Buffer or Uint16Array

    const row = Uint16Array.from({ length: 120 }, (_, x) => color565(x * 2, x * 2, x * 2));
    await tft.beginPixels(60, 240, 120, 16);                             // Open memory write, (x, y, w, h) → Promise<void>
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
    await tft.setInversion(true);                                        // Inversion, (on) → Promise<void>
    await sleep(1000);
    await tft.setInversion(false);                                       // Inversion, (on) → Promise<void>

    await tft.setScrollArea(20, 20);                                     // Scroll areas, (top=0, bottom=0) → Promise<void>
                                                                         // fixed rows at top and bottom; rotation 0 only
    for (let offset = 0; offset <= 280; offset += 4) {
        await tft.scroll(offset);                                        // Scroll, (offset) → Promise<void>
        await sleep(10);
    }
    await tft.scrollOff();                                               // Leave scroll mode, () → Promise<void>

    await tft.setPartialArea(80, 239);                                   // Partial area, (firstRow, lastRow) → Promise<void>
    await sleep(1000);
    await tft.partialOff();                                              // Normal mode, () → Promise<void>
    await tft.setIdle(true);                                             // Idle mode (8 colours), (on) → Promise<void>
    await sleep(1000);
    await tft.setIdle(false);                                            // Idle mode (8 colours), (on) → Promise<void>
    await tft.setTearing(true, false);                                   // TE output, (on, hblank=false) → Promise<void>
    await tft.setTearing(false);                                         // TE output, (on, hblank=false) → Promise<void>
    await tft.setGammaCurve(2);                                          // Gamma curve, (curve 1..4) → Promise<void>
    await tft.setGammaCurve(1);                                          // Gamma curve, (curve 1..4) → Promise<void>

    await tft.setBrightness(128);                                        // Display brightness, (value 0..255) → Promise<void>
                                                                         // only visible if the backlight is driven from LEDPWM
    await tft.setContentAdaptive(1);                                     // Adaptive brightness, (mode 0..3) → Promise<void>
    await tft.setFrameRate(27, 0);                                       // Frame rate, (rtna 16..31, diva=0) → Promise<void>
                                                                         // 27 = 70 Hz
    await tft.setInversionControl(false, true, false);                   // Drive inversion, (normal, idle, partial) → Promise<void>
    await tft.setPowerControl(35, 0);                                    // GVDD and step-up, (vrh 3..63, bt 0..3) → Promise<void>
    await tft.setVcom(62, 40);                                           // VCOM levels, (vmh 0..127, vml 0..100) → Promise<void>
    await tft.setVcomOffset(-58);                                        // VCOM offset, (offset -63..63) → Promise<void>
    const positive = [0x0F, 0x31, 0x2B, 0x0C, 0x0E, 0x08, 0x4E, 0xF1, 0x37, 0x07, 0x10, 0x03, 0x0E, 0x09, 0x00];
    const negative = [0x00, 0x0E, 0x14, 0x03, 0x11, 0x07, 0x31, 0xC1, 0x48, 0x08, 0x0F, 0x0C, 0x31, 0x36, 0x0F];
    await tft.setGammaTable(positive, negative);                         // Gamma tables, (positive 15 B, negative 15 B) → Promise<void>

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
