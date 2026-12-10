// SSD1315 demo example: 0.96" 128 x 64 OLED module (SSD1315) over I2C on a Raspberry Pi (Node.js).
// Wiring: SDA=GPIO2, SCL=GPIO3 (/dev/i2c-1), VCC = 3V3 (the module generates the OLED supply with the SSD1315 charge pump); address 0x3C (SA0 = low) or 0x3D (SA0 = high). Demo: a bouncing ball inside a border, a contrast fade, inverse flashes, hardware scroll and sleep.
'use strict';
const { I2CConnection } = require('../../../src/connection/i2c');
const { SSD1315Full } = require('../../../src/chips/display/ssd1315');

const connection = new I2CConnection(1, 0x3C); // Create I2C connection, (busNumber=1, addr=0x3C)
const lcd = new SSD1315Full(connection); // Create SSD1315 driver, (connection, width=128, height=64, externalVcc=false, internalIref=null)

(async () => {
    await lcd.ready();
    // --- Draw the border once ---
    // A one-pixel border around the 128 x 64 panel; the ball bounces inside it.
    lcd.clear();                                                      // Clear framebuffer, ()
    lcd.drawRect(0, 0, 128, 64);                                      // Draw rectangle, (x, y, w, h, on=true, fill=false)
    await lcd.show();                                                 // Send framebuffer to the display, () → Promise<void>

    // --- Bounce a 6 x 6 ball at about 20 frames per second ---
    // The ball is erased and redrawn in the framebuffer, then the frame is sent with show().
    let bx = 20, by = 12, dx = 3, dy = 2;
    for (let frame = 0; frame < 200; frame++) {
        lcd.drawRect(bx, by, 6, 6, false, true);                      // Draw rectangle, (x, y, w, h, on=true, fill=false)
        bx += dx;
        by += dy;
        if (bx < 2 || bx > 120) { dx = -dx; bx += 2 * dx; }
        if (by < 2 || by > 56) { dy = -dy; by += 2 * dy; }
        lcd.drawRect(bx, by, 6, 6, true, true);                       // Draw rectangle, (x, y, w, h, on=true, fill=false)
        await lcd.show();                                             // Send framebuffer to the display, () → Promise<void>
        await new Promise((r) => setTimeout(r, 50));
    }

    // --- Fade the contrast down and back up ---
    // 255 -> 0 -> 255 in steps of 5 shows the full range of the segment drive current.
    for (let v = 255; v >= 0; v -= 5) {
        await lcd.setContrast(v);                                     // Set contrast, (value 0..255) → Promise<void>
        await new Promise((r) => setTimeout(r, 20));
    }
    for (let v = 0; v <= 255; v += 5) {
        await lcd.setContrast(v);                                     // Set contrast, (value 0..255) → Promise<void>
        await new Promise((r) => setTimeout(r, 20));
    }

    // --- Flash the inverse display twice ---
    for (let i = 0; i < 2; i++) {
        await lcd.setInvert(true);                                    // Invert display, (on) → Promise<void>
        await new Promise((r) => setTimeout(r, 400));
        await lcd.setInvert(false);                                   // Invert display, (on) → Promise<void>
        await new Promise((r) => setTimeout(r, 400));
    }

    // --- Hardware scroll ---
    // The scroll engine moves all eight pages right in the controller without re-sending any data;
    // RAM access is prohibited while it runs, so it is stopped before the next show().
    await lcd.setScrollHorizontal(true, 0, 7, 7);                     // Set horizontal scroll, (right, startPage, endPage, interval 0..7) → Promise<void>
    await lcd.scrollStart();                                          // Start scrolling, () → Promise<void>
    await new Promise((r) => setTimeout(r, 5000));
    await lcd.scrollStop();                                           // Stop scrolling, () → Promise<void>

    // A diagonal scroll moves one row vertically per step in addition.
    await lcd.setScrollVertical(true, 0, 7, 7, 1);                    // Set diagonal scroll, (right, startPage, endPage, interval 0..7, rows 1..63) → Promise<void>
    await lcd.scrollStart();                                          // Start scrolling, () → Promise<void>
    await new Promise((r) => setTimeout(r, 5000));
    await lcd.scrollStop();                                           // Stop scrolling, () → Promise<void>

    // --- Fade and blink (SSD1315) ---
    // The fade engine dims the whole display without touching the RAM; "off" restores the RAM output.
    await lcd.setFade('blink', 4);                                    // Fade out / blink, (mode off|fade|blink, interval 0..15) → Promise<void>
    await new Promise((r) => setTimeout(r, 5000));
    await lcd.setFade('off', 0);                                      // Fade out / blink, (mode off|fade|blink, interval 0..15) → Promise<void>

    // --- Content-scroll marquee ---
    // scroll_content moves the RAM content of the window (pages 2..5, columns 8..120) one column per call;
    // the bars are drawn once, the chip does the marching. The incoming column would be written at the edge by the caller.
    lcd.clear();                                                      // Clear framebuffer, ()
    lcd.drawRect(0, 0, 128, 64);                                      // Draw rectangle, (x, y, w, h, on=true, fill=false)
    lcd.drawRect(24, 16, 12, 32, true, true);                         // Draw rectangle, (x, y, w, h, on=true, fill=false)
    lcd.drawRect(56, 16, 12, 32, true, true);                         // Draw rectangle, (x, y, w, h, on=true, fill=false)
    lcd.drawRect(88, 16, 12, 32, true, true);                         // Draw rectangle, (x, y, w, h, on=true, fill=false)
    await lcd.show();                                                 // Send framebuffer to the display, () → Promise<void>
    for (let i = 0; i < 40; i++) {
        await lcd.scrollContent(false, 2, 5, 8, 120);                 // Scroll RAM content one column, (right, startPage, endPage, startCol, endCol) → Promise<void>
        await new Promise((r) => setTimeout(r, 50));
    }

    // --- Zoom ---
    // Zoom shows rows 0..31 on two display rows each and needs the alternative COM configuration.
    await lcd.setComConfig(true);                                     // Set COM pin configuration, (alternative, remap=false) → Promise<void>
    await lcd.setZoom(true);                                          // Zoom in, (on) → Promise<void>
    await new Promise((r) => setTimeout(r, 2000));
    await lcd.setZoom(false);                                         // Zoom in, (on) → Promise<void>

    // --- Fade and blink (SSD1315) ---
    // The fade engine dims the whole display without touching the RAM; "off" restores the RAM output.
    await lcd.setFade('blink', 4);                                    // Fade out / blink, (mode off|fade|blink, interval 0..15) → Promise<void>
    await new Promise((r) => setTimeout(r, 5000));
    await lcd.setFade('off', 0);                                      // Fade out / blink, (mode off|fade|blink, interval 0..15) → Promise<void>

    // --- Content-scroll marquee ---
    // scroll_content moves the RAM content of the window (pages 2..5, columns 8..120) one column per call;
    // the bars are drawn once, the chip does the marching. The incoming column would be written at the edge by the caller.
    lcd.clear();                                                      // Clear framebuffer, ()
    lcd.drawRect(0, 0, 128, 64);                                      // Draw rectangle, (x, y, w, h, on=true, fill=false)
    lcd.drawRect(24, 16, 12, 32, true, true);                         // Draw rectangle, (x, y, w, h, on=true, fill=false)
    lcd.drawRect(56, 16, 12, 32, true, true);                         // Draw rectangle, (x, y, w, h, on=true, fill=false)
    lcd.drawRect(88, 16, 12, 32, true, true);                         // Draw rectangle, (x, y, w, h, on=true, fill=false)
    await lcd.show();                                                 // Send framebuffer to the display, () → Promise<void>
    for (let i = 0; i < 40; i++) {
        await lcd.scrollContent(false, 2, 5, 8, 120);                 // Scroll RAM content one column, (right, startPage, endPage, startCol, endCol) → Promise<void>
        await new Promise((r) => setTimeout(r, 50));
    }

    // --- Zoom ---
    // Zoom shows rows 0..31 on two display rows each and needs the alternative COM configuration.
    await lcd.setComConfig(true);                                     // Set COM pin configuration, (alternative, remap=false) → Promise<void>
    await lcd.setZoom(true);                                          // Zoom in, (on) → Promise<void>
    await new Promise((r) => setTimeout(r, 2000));
    await lcd.setZoom(false);                                         // Zoom in, (on) → Promise<void>

    // --- Power down ---
    // Sleep turns the display off; RAM and registers are kept.
    await lcd.sleep();                                                // Enter sleep, () → Promise<void>
    connection.close();
    process.exit(0);
})().catch((e) => { console.error(e); process.exit(1); });
