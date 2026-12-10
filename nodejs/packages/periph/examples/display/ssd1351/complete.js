// SSD1351 complete example: every Full method on a Waveshare 1.5inch RGB OLED, Raspberry Pi (Node.js).
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17 (no BUSY line).
'use strict';
const { Default } = require('opengpio');
const { DisplayConnection } = require('../../../src/connection/display');
const { GpioOutputPin } = require('../../../src/connection/output_pin');
const { SSD1351Full, rgb, BLACK, WHITE, RED, GREEN, BLUE, YELLOW, CYAN, MAGENTA, MODE_OFF, MODE_ON, MODE_NORMAL, MODE_INVERSE } = require('../../../src/chips/display/ssd1351');

const dc   = new GpioOutputPin(Default.output({ chip: 0, line: 25 }));   // Create D/C# pin, (chip, line=25) → OutputPin
const res  = new GpioOutputPin(Default.output({ chip: 0, line: 17 }));   // Create RES# pin, (chip, line=17) → OutputPin
const connection = new DisplayConnection({ busNumber: 0, deviceNumber: 0, dc, res }); // Create display connection, (busNumber, deviceNumber, dc, res, busy=none)
const oled = new SSD1351Full(connection);                                        // Create SSD1351 driver, (connection, width=128, height=128, remap=0x44)
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    await oled.ready();

    oled.clear(BLACK);                                                   // Fill framebuffer, (color=BLACK)
                                                                         // sets every pixel; the display is unchanged until show()
    oled.fill(BLUE);                                                     // Fill framebuffer, (color)
    oled.drawRect(0, 0, 128, 128, WHITE);                                // Rectangle outline, (x, y, w, h, color=WHITE, fill=false)
    oled.drawRect(8, 8, 40, 30, RED, true);                              // Filled rectangle, (x, y, w, h, color=WHITE, fill=false)
    oled.drawLine(0, 0, 127, 127, GREEN);                                // Software line, (x0, y0, x1, y1, color=WHITE)
                                                                         // Bresenham diagonal; the chip has no drawing engine
    oled.drawLine(0, 127, 127, 0, CYAN);                                 // Software line, (x0, y0, x1, y1, color=WHITE)
    const sprite = Buffer.alloc(128);
    for (let i = 0; i < 64; i++) {
        const c = ((i >> 3) + (i & 7)) & 1 ? YELLOW : MAGENTA;
        sprite[2 * i] = c >> 8;
        sprite[2 * i + 1] = c & 0xFF;
    }
    oled.blit(90, 10, sprite, 8, 8);                                     // Copy RGB565 bitmap, (x, y, data, w, h)
                                                                         // two bytes per pixel, high byte first
    oled.setPixel(64, 64, WHITE);                                        // Set one pixel, (x, y, color=WHITE)
    console.log(oled.getPixel(64, 64).toString(16));                     // Read framebuffer pixel, (x, y) → number RGB565
    await oled.show();                                                   // Send framebuffer, () → Promise<void>
                                                                         // windows 0..127 x 0..127 then one 0x5C write of 32768 bytes
    await sleep(2000);

    oled.fill(BLACK);                                                    // Fill framebuffer, (color)
    oled.drawRect(40, 40, 48, 48, WHITE, true);                          // Filled rectangle, (x, y, w, h, color=WHITE, fill=false)
    await oled.showRegion(32, 32, 64, 64);                               // Send region, (x, y, w, h)
                                                                         // only the rows of the window are transferred
    await sleep(2000);

    await oled.setDisplayMode(MODE_INVERSE);                             // Display mode, (mode)
    await sleep(1500);
    await oled.setDisplayMode(MODE_ON);                                  // Display mode, (mode)
    await sleep(1000);
    await oled.setDisplayMode(MODE_OFF);                                 // Display mode, (mode)
    await sleep(1000);
    await oled.setDisplayMode(MODE_NORMAL);                              // Display mode, (mode)

    await oled.setContrast(0x30, 0x30, 0x30);                            // Channel contrast, (a, b, c) 0..255
    await sleep(1000);
    await oled.setContrast(0x8A, 0x51, 0x8A);                            // Channel contrast, (a, b, c) 0..255
    await oled.setMasterContrast(4);                                     // Master contrast, (n 1..16) n/16
    await sleep(1000);
    await oled.setMasterContrast(16);                                    // Master contrast, (n 1..16) n/16

    await oled.setFlip(true, false);                                     // Mirror, (horizontal, vertical)
    await oled.show();                                                   // Send framebuffer, () → Promise<void>
    await sleep(1500);
    await oled.setFlip(false, false);                                    // Mirror, (horizontal, vertical)
    await oled.setColorOrder(false);                                     // Colour sequence, (bgr)
    await oled.show();                                                   // Send framebuffer, () → Promise<void>
    await sleep(1500);
    await oled.setColorOrder(true);                                      // Colour sequence, (bgr)
    await oled.setStartLine(32);                                         // RAM row shown at COM0, (line 0..127)
    await sleep(1000);
    await oled.setStartLine(0);                                          // RAM row shown at COM0, (line 0..127)
    await oled.setDisplayOffset(0);                                      // Vertical COM shift, (offset 0..127)
    await oled.setMultiplex(128);                                        // Multiplex ratio, (ratio 16..128)
    await oled.setClock(0, 15);                                          // Clock, (divideCode 0..10, osc 0..15)
    await oled.setPhaseLength(2, 8);                                     // Phase lengths, (phase1, phase2)
    await oled.setSecondPrecharge(8);                                    // Second pre-charge, (period 1..15)
    await oled.setPrechargeVoltage(0x17);                                // Pre-charge voltage, (value 0..31)
    await oled.setVcomh(5);                                              // VCOMH, (value 0..7)
    await oled.setGrayTable();                                           // Linear gray table, (settings=null)
    await oled.setVsl(false);                                            // VSL source, (internal)
    await oled.setVddRegulator(true);                                    // VDD regulator, (internal)
    await oled.setGpio(0, 0);                                            // GPIO modes, (gpio0, gpio1)
    await oled.setCommandLock(false);                                    // Command lock, (lock)

    await oled.scrollHorizontal(true, 1, 0, 128, 1);                     // Scroll setup, (right, columns, startRow, rows, interval 1..3)
    await oled.scrollStart();                                            // Start scrolling, ()
    await sleep(4000);
    await oled.scrollStop();                                             // Stop scrolling and redraw RAM, ()

    await oled.sleep();                                                  // Sleep, (deep=false)
    await sleep(1000);
    await oled.wake();                                                   // Wake, ()
    await oled.sendCommand(0xA6);                                        // Raw command, (command, params=[])
    await oled.displayOff();                                             // Display off, ()
    connection.close();
    process.exit(0);
})().catch((e) => { console.error(e); process.exit(1); });
