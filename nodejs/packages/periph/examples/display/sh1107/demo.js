// SH1107 demo example: 1.5" 128 x 128 OLED module (SH1107) over I2C on a Raspberry Pi (Node.js).
// Wiring: SDA=GPIO2, SCL=GPIO3 (/dev/i2c-1), VCC = 3V3; address 0x3C (SA0 = VSS) or 0x3D (SA0 = VDD1). Demo: a bouncing ball inside a border, a contrast fade, inverse flashes, hardware scroll and sleep.
'use strict';
const { I2CConnection } = require('../../../src/connection/i2c');
const { SH1107Full } = require('../../../src/chips/display/sh1107');

const connection = new I2CConnection(1, 0x3C);                        // Create I2C connection, (busNumber=1, addr=0x3C)
const lcd = new SH1107Full(connection);                               // Create SH1107 driver, (connection, width=128, height=128, internalDcdc=true)

(async () => {
    await lcd.ready();
    // --- Draw the border once ---
    // A one-pixel border around the 128 x 128 panel; the ball bounces inside it.
    lcd.clear();                                                      // Clear framebuffer, ()
    lcd.drawRect(0, 0, 128, 128);                                     // Draw rectangle, (x, y, w, h, on=true, fill=false)
    await lcd.show();                                                 // Send framebuffer to the display, () → Promise<void>

    // --- Bounce a 6 x 6 ball at about 20 frames per second ---
    // The ball is erased and redrawn in the framebuffer, then the frame is sent with show().
    let bx = 20, by = 12, dx = 3, dy = 2;
    for (let frame = 0; frame < 200; frame++) {
        lcd.drawRect(bx, by, 6, 6, false, true);                      // Draw rectangle, (x, y, w, h, on=true, fill=false)
        bx += dx;
        by += dy;
        if (bx < 2 || bx > 120) { dx = -dx; bx += 2 * dx; }
        if (by < 2 || by > 120) { dy = -dy; by += 2 * dy; }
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
    // Stepping the display start line moves the image up inside the controller, no data is re-sent;
    // the picture wraps around after 128 lines.
    for (let line = 0; line < 128; line++) {
        await lcd.setStartLine(line);                                 // Scroll the image up, (line 0..127) → Promise<void>
        await new Promise((r) => setTimeout(r, 30));
    }
    for (let line = 127; line >= 0; line--) {
        await lcd.setStartLine(line);                                 // Scroll the image up, (line 0..127) → Promise<void>
        await new Promise((r) => setTimeout(r, 30));
    }

    // --- Power down ---
    // Sleep turns the display and the charge pump off; RAM and registers are kept.
    await lcd.sleep();                                                // Enter sleep, () → Promise<void>
    connection.close();
    process.exit(0);
})().catch((e) => { console.error(e); process.exit(1); });
