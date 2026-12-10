// SSD1327 demo example: 1.5" 128 x 128 16-gray OLED module (SSD1327) over I2C on a Raspberry Pi (Node.js).
// Wiring: SDA=GPIO2, SCL=GPIO3 (/dev/i2c-1), VCC = 3V3, panel supply VCC (8-18 V) on the module; address 0x3C (SA0 = VSS) or 0x3D (SA0 = VCI). For 4-wire SPI use SSD1327SpiFull with a DisplayConnection (no BUSY). Demo: 16 gray bars with a border and diagonal, a contrast fade, inverse flashes, a gamma gray table, hardware scroll and sleep.
'use strict';
const { I2CConnection } = require('../../../src/connection/i2c');
const { SSD1327Full } = require('../../../src/chips/display/ssd1327');

const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const connection = new I2CConnection(1, 0x3C);                        // Create I2C connection, (busNumber=1, addr=0x3C)
const lcd = new SSD1327Full(connection);                              // Create SSD1327 driver, (connection, width=128, height=128, remap=0x00)

async function drawRamp() {
    lcd.clear();                                                      // Clear framebuffer, (gray 0..15 = 0)
    for (let g = 0; g < 16; g++) lcd.drawRect(g * 8, 0, 8, 128, g, true);   // Draw filled rectangle, (x, y, w, h, gray = 15, fill = false)
    lcd.drawRect(0, 0, 128, 128, 15);                                 // Draw rectangle outline, (x, y, w, h, gray = 15, fill = false)
    lcd.drawLine(0, 0, 127, 127, 8);                                  // Draw line, (x0, y0, x1, y1, gray = 15)
    await lcd.show();                                                 // Send framebuffer to the display, ()
}

(async () => {
    await lcd.ready();

    // --- 16 vertical gray bars ---
    // Bar g has gray level g, so the ramp shows the whole linear gray-scale table.
    await drawRamp();

    // --- Fade the contrast down and back up ---
    for (let v = 255; v >= 0; v -= 5) { await lcd.setContrast(v); await wait(20); }   // Set contrast, (value 0..255)
    for (let v = 0; v <= 255; v += 5) { await lcd.setContrast(v); await wait(20); }

    // --- Flash the inverse display twice ---
    for (let i = 0; i < 2; i++) {
        await lcd.setInvert(true);                                    // Invert display, (on)
        await wait(400);
        await lcd.setInvert(false);                                   // Invert display, (on)
        await wait(400);
    }

    // --- Gamma-corrected gray table ---
    // Squared pulse widths make the dark bars darker; the framebuffer is redrawn unchanged.
    const gamma = [];
    for (let g = 1; g <= 15; g++) gamma.push(1 + Math.floor(g * g * 27 / 196) + g);
    await lcd.setGrayTable(gamma);                                    // Gray table, (15 strictly increasing widths 1..63, or null)
    await drawRamp();
    await wait(2000);
    await lcd.setGrayTable(null);                                     // Gray table, (null = linear)
    await drawRamp();

    // --- Hardware horizontal scroll for five seconds ---
    await lcd.setScrollHorizontal(true, 0, 127, 0);                   // Scroll setup, (right, startRow, endRow, interval 0..7, startCol = 0, endCol = 63)
    await lcd.scrollStart();                                          // Start scrolling, ()
    await wait(5000);
    await lcd.scrollStop();                                           // Stop scrolling and rewrite the RAM, ()

    // --- Power down ---
    // Deep sleep switches the display and the internal VDD regulator off; the RAM is kept.
    await lcd.sleep();                                                // Enter sleep, (deep = true)
})().catch((e) => { console.error(e); process.exit(1); });
