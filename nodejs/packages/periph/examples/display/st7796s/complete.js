// ST7796S complete example: every Full method on a 320 x 480 TFT module (Node.js, Raspberry Pi).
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
const tft = new ST7796SFull(connection);                                 // Create ST7796S driver, (connection, {rotation=0, mirrorX=true, invert=false, bgr=true})
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    await tft.ready();
    console.log(tft.width, tft.height);                                  // Logical size, → number
    await tft.fill(BLACK);                                               // Fill screen, (color) → Promise<void>
    await tft.fillRect(10, 10, 60, 40, RED);                             // Fill rectangle, (x, y, w, h, color) → Promise<void>
                                                                         // clipped to the screen; fully off screen sends nothing
    await tft.drawPixel(5, 5, WHITE);                                    // Set one pixel, (x, y, color) → Promise<void>
    await tft.drawHline(0, 60, 320, YELLOW);                             // Horizontal line, (x, y, length, color) → Promise<void>
    await tft.drawVline(160, 0, 480, CYAN);                              // Vertical line, (x, y, length, color) → Promise<void>
    await tft.drawLine(0, 0, 319, 479, GREEN);                           // Line, (x0, y0, x1, y1, color) → Promise<void>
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
    for (let offset = 0; offset <= 440; offset += 4) {
        await tft.scroll(offset);                                        // Scroll, (offset) → Promise<void>
        await sleep(10);
    }
    await tft.scrollOff();                                               // Leave scroll mode, () → Promise<void>

    await tft.setPartialArea(120, 359);                                   // Partial area, (firstRow, lastRow) → Promise<void>
    await sleep(1000);
    await tft.partialOff();                                              // Normal mode, () → Promise<void>
    await tft.setIdle(true);                                             // Idle mode (8 colours), (on) → Promise<void>
    await sleep(1000);
    await tft.setIdle(false);                                            // Idle mode (8 colours), (on) → Promise<void>
    await tft.setTearing(true, false);                                   // TE output, (on, hblank=false) → Promise<void>
    await tft.setTearing(false);                                         // TE output, (on, hblank=false) → Promise<void>
    try {
        await tft.setGammaCurve(1);                                     // Gamma curve, (curve) → Promise
    } catch (e) {                                                    // not supported: the ST7796S has no gamma curves
        console.log(e.message);
    }

    await tft.setBrightness(128);                                       // Display brightness, (value 0..255) → Promise
                                                                        // only visible if the backlight is driven from the PWM output
    await tft.setContentAdaptive(1);                                    // Adaptive brightness, (mode 0..3) → Promise
    await tft.setFrameRate(10, 16, 0);                                  // Frame rate, (frs=10, rtna=16, diva=0) → Promise
                                                                        // 60 Hz; unlocks and locks the command set
    await tft.setDotInversion(1);                                       // Drive inversion, (dots 0, 1, 2) → Promise
    await tft.setPowerControl(6);                                       // Grayscale voltage, (vrh 0..39) → Promise
    await tft.setGateVoltages(2, 5);                                    // Gate voltages, (vghs 0..7, vgls 0..7) → Promise
    await tft.setVcom(24);                                              // VCOM level, (vcmp 0..63) → Promise
    await tft.setVcomOffset(0);                                         // VCOM offset, (offset -32..31) → Promise
    const positive = [0xF0, 0x09, 0x0B, 0x06, 0x04, 0x15, 0x2F, 0x54, 0x42, 0x3C, 0x17, 0x14, 0x18, 0x1B];
    const negative = [0xE0, 0x09, 0x0B, 0x06, 0x04, 0x03, 0x2B, 0x43, 0x42, 0x3B, 0x16, 0x14, 0x17, 0x1B];
    await tft.setGammaTable(positive, negative);                        // Gamma tables, (positive 14 B, negative 14 B) → Promise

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
