// PCD8544 complete example: 84 x 48 Nokia 5110 LCD module on a Raspberry Pi (Node.js).
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CE=GPIO8 (CE0), DC=GPIO25, RST=GPIO17.
// Complete: every Full method - drawing, contrast, modes, power-down.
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
    // Contrast troubleshooting: blank screen → VOP too low, solid black → too high; adjust
    // contrast first, then bias (many Nokia modules use bias 4).

    // Framebuffer drawing: everything is composed in RAM and sent with show().
    lcd.clear();                                                         // Clear framebuffer, () → void
                                                                         // the panel is unchanged until show()
    lcd.fill(true);                                                      // Fill framebuffer, (on=true) → void
                                                                         // sets (or clears) every pixel
    lcd.fill(false);                                                     // Fill framebuffer, (on=true) → void
    lcd.drawRect(0, 0, 84, 48);                                          // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
    lcd.drawLine(0, 0, 83, 47);                                          // Draw line, (x0, y0, x1, y1, on=true) → void
                                                                         // Bresenham line into the framebuffer
    lcd.drawRect(6, 6, 20, 14, true, true);                              // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
                                                                         // filled rectangle
    lcd.setPixel(42, 24, true);                                          // Set pixel, (x, y, on=true) → void
    const lit = lcd.getPixel(42, 24);                                    // Read framebuffer pixel, (x, y) → boolean
                                                                         // reads the framebuffer, not the panel
    const icon = Buffer.from([0x3C, 0x42, 0x81, 0xA5, 0x81, 0xA5, 0x99, 0x42]);
    lcd.blit(60, 16, icon);                                              // Copy bitmap, (x, y multiple of 8, columns, heightPages=1) → void
    await lcd.show();                                                    // Send framebuffer to the display, () → Promise<void>
    await sleep(2000);
    await lcd.showPage(2);                                               // Send one framebuffer bank, (page 0..5) → Promise<void>
                                                                         // cheaper partial update of 8 rows

    // LCD drive: contrast (VOP) first, bias second.
    await lcd.setContrast(70);                                           // Set LCD voltage VOP, (value 0..90) → Promise<void>
                                                                         // VLCD = 3.06 V + VOP * 0.06 V; 0 switches the generator off
    await sleep(1000);
    await lcd.setContrast(60);                                           // Set LCD voltage VOP, (value 0..90) → Promise<void>
    await lcd.setBias(4);                                                // Set bias system, (bias 0..7) → Promise<void>
                                                                         // 1/(11 - bias)
    await sleep(1000);
    await lcd.setBias(3);                                                // Set bias system, (bias 0..7) → Promise<void>
    await lcd.setTempCoefficient(2);                                     // Set VLCD temperature coefficient, (tc 0..3) → Promise<void>
                                                                         // about 1, 9, 17, 24 mV/K
    await lcd.setTempCoefficient(0);                                     // Set VLCD temperature coefficient, (tc 0..3) → Promise<void>

    // Display modes.
    await lcd.setInvert(true);                                           // Invert display, (on) → Promise<void>
                                                                         // RAM is unchanged
    await sleep(1000);
    await lcd.setInvert(false);                                          // Invert display, (on) → Promise<void>
    await lcd.setAllOn(true);                                            // Force all segments on, (on) → Promise<void>
                                                                         // RAM is kept
    await sleep(1000);
    await lcd.setAllOn(false);                                           // Force all segments on, (on) → Promise<void>
    await lcd.setDisplay(false);                                         // Display on/off, (on) → Promise<void>
                                                                         // off blanks the panel; RAM and settings are kept
    await sleep(1000);
    await lcd.setDisplay(true);                                          // Display on/off, (on) → Promise<void>

    // Power, maintenance and raw commands.
    await lcd.sleep();                                                   // Enter power-down, () → Promise<void>
                                                                         // blanks and zeroes the display RAM, keeps the framebuffer
    await sleep(1000);
    await lcd.wake();                                                    // Leave power-down, () → Promise<void>
                                                                         // rewrites the RAM from the framebuffer
    await lcd.refresh();                                                 // Reset and restore the controller, () → Promise<void>
                                                                         // hardware reset, every cached setting, the picture
    await lcd.sendCommand(0x00);                                         // Send raw command bytes, (...bytes) → Promise<void>
                                                                         // NOP; leave the basic instruction set selected
    console.log('pixel read back:', lit);
    connection.close();
    process.exit(0);
})().catch((e) => { console.error(e); process.exit(1); });
