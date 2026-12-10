// SSD1327 complete example: every SSD1327Full method on a 1.5" 128 x 128 16-gray OLED module over I2C on a Raspberry Pi (Node.js).
// Wiring: SDA=GPIO2, SCL=GPIO3 (/dev/i2c-1), VCC = 3V3, panel supply VCC (8-18 V) on the module; address 0x3C (SA0 = VSS) or 0x3D (SA0 = VCI). For 4-wire SPI use SSD1327SpiFull with a DisplayConnection (no BUSY). Complete use: drawing, bitmaps, partial update, contrast, modes, flip, scroll and sleep.
'use strict';
const { I2CConnection } = require('../../../src/connection/i2c');
const { SSD1327Full } = require('../../../src/chips/display/ssd1327');

const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const connection = new I2CConnection(1, 0x3C);                        // Create I2C connection, (busNumber=1, addr=0x3C)
const lcd = new SSD1327Full(connection);                              // Create SSD1327 driver, (connection, width=128, height=128, remap=0x00)

(async () => {
    await lcd.ready();
    lcd.clear();                                                      // Clear framebuffer, (gray 0..15 = 0)
    lcd.fill(3);                                                      // Fill framebuffer, (gray 0..15 = 15)
    lcd.setPixel(64, 64, 15);                                         // Set pixel, (x, y, gray 0..15 = 15)
    console.log(lcd.getPixel(64, 64));                                // Read framebuffer pixel, (x, y) -> gray 0..15
    lcd.drawLine(0, 0, 127, 127, 15);                                 // Draw line, (x0, y0, x1, y1, gray = 15)
    lcd.drawRect(10, 10, 50, 30, 12);                                 // Draw rectangle outline, (x, y, w, h, gray = 15, fill = false)
    lcd.drawRect(70, 10, 50, 30, 8, true);                            // Draw filled rectangle, (x, y, w, h, gray = 15, fill = false)
    lcd.blit(10, 60, Buffer.from([0x3C, 0x42, 0x81, 0x81, 0x81, 0x81, 0x42, 0x3C]), 8, 8, 15);   // Copy 1-bpp bitmap, (x, y, data, w, h, gray = 15)
    lcd.blitGray(30, 60, Buffer.from([0x10, 0x32, 0x54, 0x76]), 8, 1);   // Copy 4-bpp bitmap, (x, y, data, w, h)
    await lcd.show();                                                 // Send framebuffer to the display, ()
    lcd.drawRect(100, 100, 20, 20, 15, true);
    await lcd.showRegion(100, 100, 20, 20);                           // Send a window only, (x, y, w, h)

    await lcd.setContrast(0x40);                                      // Set contrast, (value 0..255)
    await lcd.setInvert(true);                                        // Invert display, (on)
    await wait(500);
    await lcd.setInvert(false);
    await lcd.setAllOn(1);                                            // Test modes, (mode 0 normal, 1 all GS15, 2 all GS0)
    await wait(500);
    await lcd.setAllOn(0);
    await lcd.setFlip(true, false);                                   // Mirror the picture, (horizontal, vertical)
    await wait(500);
    await lcd.setFlip(false, false);
    await lcd.setRemap(0x00);                                         // Raw re-map byte, (value)
    await lcd.setStartLine(0);                                        // Display start line, (line 0..127)
    await lcd.setDisplayOffset(0);                                    // Display offset, (offset 0..127)
    await lcd.setMultiplex(128);                                      // Multiplex ratio, (ratio 16..128)
    await lcd.setClock(1, 0);                                         // Clock, (divide 1..16, osc 0..15)
    await lcd.setPhaseLength(4, 7);                                   // Phase length, (phase1 1..15, phase2 1..15)
    await lcd.setSecondPrecharge(false, 4);                           // Second pre-charge, (enable, period 1..15 = 4)
    await lcd.setPrechargeVoltage(5);                                 // Pre-charge voltage, (value 0..8)
    await lcd.setVcomh(5);                                            // VCOMH level, (value 0..7)
    await lcd.setGrayTable([1, 2, 3, 4, 6, 8, 10, 12, 14, 16, 18, 20, 22, 24, 28]);   // Gray table, (15 strictly increasing widths 1..63, or null)
    await lcd.setGrayTable(null);                                     // Linear gray table
    await lcd.setVddRegulator(true);                                  // VDD regulator, (internal)
    await lcd.setExternalVsl(false);                                  // External VSL, (external)
    await lcd.setGpio(2);                                             // GPIO pins, (mode 0..3)
    await lcd.setCommandLock(false);                                  // Command lock, (lock)
    await lcd.sendCommand(0x84);                                      // Raw command bytes, (...values)
    await lcd.setDisplay(true);                                       // Display on/off, (on)

    await lcd.setScrollHorizontal(true, 0, 127, 0);                   // Scroll setup, (right, startRow, endRow, interval 0..7, startCol = 0, endCol = 63)
    await lcd.scrollStart();                                          // Start scrolling, ()
    await wait(3000);
    await lcd.scrollStop();                                           // Stop scrolling and rewrite the RAM, ()
    await lcd.sleep();                                                // Enter sleep, (deep = true)
    await wait(1000);
    await lcd.wake();                                                 // Leave sleep, ()
})().catch((e) => { console.error(e); process.exit(1); });
