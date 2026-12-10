// SSD1312 demo example: 0.96" 128 x 64 OLED module (SSD1312) over I2C on a Raspberry Pi (Node.js).
// Wiring: SDA=GPIO2, SCL=GPIO3 (/dev/i2c-1), VCC = 3V3 (the module generates the OLED supply with the SSD1312 charge pump); address 0x3C (SA0 = low) or 0x3D (SA0 = high). Demo: a bouncing ball inside a border, a contrast fade, inverse flashes and sleep.
'use strict';
const { I2CConnection } = require('../../../src/connection/i2c');
const { SSD1312Full } = require('../../../src/chips/display/ssd1312');

const connection = new I2CConnection(1, 0x3C); // Create I2C connection, (busNumber=1, addr=0x3C)
const lcd = new SSD1312Full(connection); // Create SSD1312 driver, (connection, width=128, height=64, externalVcc=false, internalIref=false)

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
    // 255 -> 1 -> 255 in steps of 5 shows the full range of the segment drive current.
    for (let v = 255; v >= 1; v -= 5) {
        await lcd.setContrast(v);                                     // Set contrast, (value 1..255) → Promise<void>
        await new Promise((r) => setTimeout(r, 20));
    }
    for (let v = 1; v <= 255; v += 5) {
        await lcd.setContrast(v);                                     // Set contrast, (value 1..255) → Promise<void>
        await new Promise((r) => setTimeout(r, 20));
    }

    // --- Flash the inverse display twice ---
    for (let i = 0; i < 2; i++) {
        await lcd.setInvert(true);                                    // Invert display, (on) → Promise<void>
        await new Promise((r) => setTimeout(r, 400));
        await lcd.setInvert(false);                                   // Invert display, (on) → Promise<void>
        await new Promise((r) => setTimeout(r, 400));
    }

    // --- Raise the charge pump to 8.0 V ---
    // The pump voltage is changed with the display off, then the display is switched on for two seconds.
    await lcd.setDisplay(false);                                      // Display on/off, (on) → Promise<void>
    await lcd.setChargePump(true, 8.0);                               // Set charge pump, (enabled, voltage 7.5|8.0|9.0|10.0) → Promise<void>
                                                                      // 0x8D 0x52 = 8.0 V; takes effect with the display on
    await lcd.setDisplay(true);                                       // Display on/off, (on) → Promise<void>
    await new Promise((r) => setTimeout(r, 2000));

    // --- Power down ---
    // Sleep turns the display off; RAM and registers are kept.
    await lcd.sleep();                                                // Enter sleep, () → Promise<void>
    connection.close();
    process.exit(0);
})().catch((e) => { console.error(e); process.exit(1); });
