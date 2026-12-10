///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2
// SSD1315 demo example: 0.96" 128 x 64 OLED module (SSD1315) over I2C on a Raspberry Pi (JVM).
// Wiring: SDA=GPIO2, SCL=GPIO3 (/dev/i2c-1), VCC = 3V3 (the module generates the OLED supply with the SSD1315 charge pump); address 0x3C (SA0 = low) or 0x3D (SA0 = high). Demo: a bouncing ball inside a border, a contrast fade, inverse flashes, hardware scroll and sleep.

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.display.SSD1315Full

fun main() {
    val bus  = System.getenv("I2C_BUS")?.toInt()  ?: 1
    val addr = System.getenv("I2C_ADDR")?.let { Integer.decode(it) } ?: 0x3C
    I2CConnection(bus, addr).use { conn ->                                    // open I2C connection, (bus, address=0x3C) → I2CConnection
        val lcd = SSD1315Full(conn)                                            // construct driver, (connection, width=128, height=64, externalVcc=false, internalIref=-1) → SSD1315Full

        // --- Draw the border once ---
        // A one-pixel border around the 128 x 64 panel; the ball bounces inside it.
        lcd.clear()                                                           // clear framebuffer, () → void
        lcd.drawRect(0, 0, 128, 64, true, false)                              // draw rectangle, (x, y, w, h, on, fill) → void
        lcd.show()                                                            // send framebuffer to the display, () → void

        // --- Bounce a 6 x 6 ball at about 20 frames per second ---
        // The ball is erased and redrawn in the framebuffer, then the frame is sent with show().
        var bx = 20
        var by = 12
        var dx = 3
        var dy = 2
        for (frame in 0 until 200) {
            lcd.drawRect(bx, by, 6, 6, false, true)                           // draw rectangle, (x, y, w, h, on, fill) → void
            bx += dx
            by += dy
            if (bx < 2 || bx > 120) { dx = -dx; bx += 2 * dx; }
            if (by < 2 || by > 56) { dy = -dy; by += 2 * dy; }
            lcd.drawRect(bx, by, 6, 6, true, true)                            // draw rectangle, (x, y, w, h, on, fill) → void
            lcd.show()                                                        // send framebuffer to the display, () → void
            Thread.sleep(50)
        }

        // --- Fade the contrast down and back up ---
        // 255 -> 1 -> 255 in steps of 5 shows the full range of the segment drive current.
        for (v in 255 downTo 1 step 5) {
            lcd.setContrast(v)                                                // set contrast, (value 0..255) → void
            Thread.sleep(20)
        }
        for (v in 1..255 step 5) {
            lcd.setContrast(v)                                                // set contrast, (value 0..255) → void
            Thread.sleep(20)
        }

        // --- Flash the inverse display twice ---
        for (i in 0 until 2) {
            lcd.setInvert(true)                                               // invert display, (on) → void
            Thread.sleep(400)
            lcd.setInvert(false)                                              // invert display, (on) → void
            Thread.sleep(400)
        }

        // --- Hardware scroll ---
        // The scroll engine moves all eight pages right in the controller without re-sending any data;
        // RAM access is prohibited while it runs, so it is stopped before the next show().
        lcd.setScrollHorizontal(true, 0, 7, 7, 0, 127)                                // set horizontal scroll, (right, startPage, endPage, interval 0..7, startCol, endCol) → void
        lcd.scrollStart()                                                     // start scrolling, () → void
        Thread.sleep(5000)
        lcd.scrollStop()                                                      // stop scrolling, () → void

        // A diagonal scroll moves one row vertically per step in addition.
        lcd.setScrollVertical(true, 0, 7, 7, 1, 1, 0, 127)                               // set diagonal scroll, (right, startPage, endPage, interval 0..7, rows 0..63, columns, startCol, endCol) → void
        lcd.scrollStart()                                                     // start scrolling, () → void
        Thread.sleep(5000)
        lcd.scrollStop()                                                      // stop scrolling, () → void

        // --- Fade and blink (SSD1315) ---
        // The fade engine dims the whole display without touching the RAM; off restores the RAM output.
        lcd.setFade(SSD1315Full.FADE_BLINK, 4)                                // fade out / blink, (mode FADE_OFF|FADE_FADE|FADE_BLINK, interval 0..15) → void
        Thread.sleep(5000)
        lcd.setFade(SSD1315Full.FADE_OFF, 0)                                  // fade out / blink, (mode FADE_OFF|FADE_FADE|FADE_BLINK, interval 0..15) → void

        // --- Content-scroll marquee ---
        // scrollContent moves the RAM content of the window (pages 2..5, columns 8..120) one column per call;
        // the bars are drawn once, the chip does the marching. The incoming column would be written at the edge by the caller.
        lcd.clear()                                                           // clear framebuffer, () → void
        lcd.drawRect(0, 0, 128, 64, true, false)                              // draw rectangle, (x, y, w, h, on, fill) → void
        lcd.drawRect(24, 16, 12, 32, true, true)                              // draw rectangle, (x, y, w, h, on, fill) → void
        lcd.drawRect(56, 16, 12, 32, true, true)                              // draw rectangle, (x, y, w, h, on, fill) → void
        lcd.drawRect(88, 16, 12, 32, true, true)                              // draw rectangle, (x, y, w, h, on, fill) → void
        lcd.show()                                                            // send framebuffer to the display, () → void
        repeat(40) {
            lcd.scrollContent(false, 2, 5, 8, 120)                            // scroll RAM content one column, (right, startPage, endPage, startCol, endCol) → void
            Thread.sleep(50)
        }

        // --- Zoom ---
        // Zoom shows rows 0..31 on two display rows each and needs the alternative COM configuration.
        lcd.setComConfig(true, false)                                         // set COM pin configuration, (alternative, remap) → void
        lcd.setZoom(true)                                                     // zoom in, (on) → void
        Thread.sleep(2000)
        lcd.setZoom(false)                                                    // zoom in, (on) → void

        // --- Power down ---
        // Sleep turns the display off; RAM and registers are kept.
        lcd.sleep()                                                           // enter sleep, () → void
    }
}
