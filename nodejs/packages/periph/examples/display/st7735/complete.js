// ST7735 complete example: every Full method on a 1.8" 128 x 160 TFT module (Node.js, Raspberry Pi).
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RES=GPIO17, BL=GPIO24.
'use strict';
const { Default } = require('opengpio');
const { DisplayConnection } = require('../../../src/connection/display');
const { GpioOutputPin } = require('../../../src/connection/output_pin');
const { ST7735Full, Panel, BLACK, WHITE, RED, GREEN, BLUE, YELLOW, CYAN, MAGENTA, color565 } = require('../../../src/chips/display/st7735');

const dc   = new GpioOutputPin(Default.output({ chip: 0, line: 25 }));   // Create D/C# pin, (chip, line=25) → OutputPin
const res  = new GpioOutputPin(Default.output({ chip: 0, line: 17 }));   // Create RES# pin, (chip, line=17) → OutputPin
const bl   = new GpioOutputPin(Default.output({ chip: 0, line: 24 }));   // Create backlight pin, (chip, line=24) → OutputPin
const connection = new DisplayConnection({ busNumber: 0, deviceNumber: 0, dc, res, bl, maxSpeedHz: 15000000 }); // Create display connection, (busNumber, deviceNumber, dc, res, bl, maxSpeedHz)
const tft = new ST7735Full(connection, { panel: Panel.GREEN_128X160 }); // Create ST7735 driver, (connection, {panel=green_128x160, rotation=0, width, height, xOffset, yOffset, invert, bgr})
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    await tft.ready();
    console.log(tft.width, tft.height);                                  // Logical size, → number
    await tft.fill(BLACK);                                               // Fill screen, (color) → Promise<void>
    await tft.fillRect(10, 10, 50, 30, RED);                             // Fill rectangle, (x, y, w, h, color) → Promise<void>
                                                                         // clipped to the screen; fully off screen sends nothing
    await tft.drawPixel(5, 5, WHITE);                                    // Set one pixel, (x, y, color) → Promise<void>
    await tft.drawHline(0, 45, 128, YELLOW);                             // Horizontal line, (x, y, length, color) → Promise<void>
    await tft.drawVline(64, 0, 160, CYAN);                               // Vertical line, (x, y, length, color) → Promise<void>
    await tft.drawLine(0, 0, 127, 159, GREEN);                           // Line, (x0, y0, x1, y1, color) → Promise<void>
                                                                         // Bresenham, straight runs are sent as one window
    await tft.drawRect(40, 55, 48, 36, MAGENTA);                         // Rectangle, (x, y, w, h, color, fill=false) → Promise<void>
    await tft.drawRect(48, 62, 32, 22, color565(255, 128, 0), true);     // Filled rectangle, (x, y, w, h, color, fill=false) → Promise<void>
                                                                         // color565 packs (r, g, b) → RGB565
    const sprite = Uint16Array.from({ length: 256 }, (_, i) => ((Math.floor(i / 16) + (i % 16)) & 1 ? WHITE : BLUE));
    await tft.blit(10, 100, 16, 16, sprite);                             // Copy bitmap, (x, y, w, h, data) → Promise<void>
                                                                         // big-endian Buffer or Uint16Array

    const row = Uint16Array.from({ length: 100 }, (_, x) => color565(x * 2, x * 2, x * 2));
    await tft.beginPixels(14, 130, 100, 16);                             // Open memory write, (x, y, w, h) → Promise<void>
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
    for (let offset = 0; offset <= 120; offset += 2) {
        await tft.scroll(offset);                                        // Scroll, (offset) → Promise<void>
        await sleep(10);
    }
    await tft.scrollOff();                                               // Leave scroll mode, () → Promise<void>

    await tft.setPartialArea(40, 119);                                   // Partial area, (firstRow, lastRow) → Promise<void>
    await sleep(1000);
    await tft.partialOff();                                              // Normal mode, () → Promise<void>
    await tft.setIdle(true);                                             // Idle mode (8 colours), (on) → Promise<void>
    await sleep(1000);
    await tft.setIdle(false);                                            // Idle mode (8 colours), (on) → Promise<void>
    await tft.setTearing(true, false);                                   // TE output, (on, hblank=false) → Promise<void>
    await tft.setTearing(false);                                         // TE output, (on, hblank=false) → Promise<void>
    await tft.setGammaCurve(2);                                          // Gamma curve, (curve 1..4) → Promise<void>
    await tft.setGammaCurve(1);                                          // Gamma curve, (curve 1..4) → Promise<void>

    await tft.setFrameRate(1, 44, 45);                                   // Frame rate, (rtna 0..15, front=44, back=45) → Promise<void>
                                                                         // 1 = about 80 Hz at 160 lines
    await tft.setInversionControl(true, true, true);                     // Inversion type, (normal, idle, partial) → Promise<void>
                                                                         // true = column inversion, false = dot inversion
    await tft.setPowerControl(5, 2, 2);                                  // Analog supply, (avdd 0..7, vrhp 0..31, vrhn 0..31) → Promise<void>
    await tft.setGateVoltage(3, 1, 1);                                   // Gate voltages, (vgh25 0..3, vgl 0..3, vgh 0..2) → Promise<void>
    await tft.setVcom(14);                                               // VCOM, (code 0..63) → Promise<void>
    const positive = [0x02, 0x1C, 0x07, 0x12, 0x37, 0x32, 0x29, 0x2D, 0x29, 0x25, 0x2B, 0x39, 0x00, 0x01, 0x03, 0x10];
    const negative = [0x03, 0x1D, 0x07, 0x06, 0x2E, 0x2C, 0x29, 0x2D, 0x2E, 0x2E, 0x37, 0x3F, 0x00, 0x00, 0x02, 0x10];
    await tft.setGammaTable(positive, negative);                         // Gamma tables, (positive 16 B, negative 16 B) → Promise<void>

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
