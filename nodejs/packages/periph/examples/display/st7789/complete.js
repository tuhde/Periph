// ST7789 complete example: every Full method on a 240 x 320 IPS TFT module (Node.js, Raspberry Pi).
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RES=GPIO17, BL=GPIO24.
'use strict';
const { Default } = require('opengpio');
const { DisplayConnection } = require('../../../src/connection/display');
const { GpioOutputPin } = require('../../../src/connection/output_pin');
const { ST7789Full, BLACK, WHITE, RED, GREEN, BLUE, YELLOW, CYAN, MAGENTA, color565 } = require('../../../src/chips/display/st7789');

const dc   = new GpioOutputPin(Default.output({ chip: 0, line: 25 }));   // Create D/C# pin, (chip, line=25) → OutputPin
const res  = new GpioOutputPin(Default.output({ chip: 0, line: 17 }));   // Create RES# pin, (chip, line=17) → OutputPin
const bl   = new GpioOutputPin(Default.output({ chip: 0, line: 24 }));   // Create backlight pin, (chip, line=24) → OutputPin
const connection = new DisplayConnection({ busNumber: 0, deviceNumber: 0, dc, res, bl, maxSpeedHz: 32000000 }); // Create display connection, (busNumber, deviceNumber, dc, res, bl, maxSpeedHz)
const tft = new ST7789Full(connection);                                 // Create ST7789 driver, (connection, {width=240, height=320, xOffset, yOffset, rotation=0, invert=true, bgr=false})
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
    await tft.setColorOrder(true);                                       // Colour order, (bgr) → Promise<void>
    await sleep(1000);
    await tft.setColorOrder(false);                                      // Colour order, (bgr) → Promise<void>
    await tft.setInversion(false);                                       // Inversion, (on) → Promise<void>
    await sleep(1000);
    await tft.setInversion(true);                                        // Inversion, (on) → Promise<void>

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
    await tft.setContentAdaptive(1, 1);                                  // Adaptive brightness, (mode 0..3, enhancement=null) → Promise<void>
    await tft.setFrameRate(15, false);                                   // Frame rate, (rtn 0..31, columnInversion=false) → Promise<void>
                                                                         // 15 = 60 Hz at the default porches
    await tft.setPorch(12, 12);                                          // Porches, (back 1..127, front 1..127) → Promise<void>
    await tft.setGateVoltage(3, 5);                                      // Gate voltages, (vgh 0..7, vgl 0..7) → Promise<void>
    await tft.setVcom(32);                                               // VCOM, (code 0..63) → Promise<void>
    await tft.setVrh(11);                                                // VRH, (code 0..39) → Promise<void>
    await tft.setVdv(32);                                                // VDV, (code 0..63) → Promise<void>
    await tft.setPowerControl(2, 2, 1);                                  // Analog supply, (avdd 0..2, avcl 0..2, vds 0..3) → Promise<void>
    const positive = [0xD0, 0x04, 0x0D, 0x11, 0x13, 0x2B, 0x3F, 0x54, 0x4C, 0x18, 0x0D, 0x0B, 0x1F, 0x23];
    const negative = [0xD0, 0x04, 0x0C, 0x11, 0x13, 0x2C, 0x3F, 0x44, 0x51, 0x2F, 0x1F, 0x1F, 0x20, 0x23];
    await tft.setGammaTable(positive, negative);                         // Gamma tables, (positive 14 B, negative 14 B) → Promise<void>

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
