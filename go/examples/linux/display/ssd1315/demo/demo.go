//go:build linux && !tinygo

// SSD1315 demo example — Linux host.
//
// 0.96" 128 x 64 OLED module (SSD1315) on /dev/i2c-N. Wiring: SDA=GPIO2, SCL=GPIO3 (Raspberry Pi), VCC = 3V3 (the module generates the OLED supply with the SSD1315 charge pump);
// address 0x3C (SA0 = low) or 0x3D (SA0 = high). Demo: a bouncing ball inside a border, a contrast fade, inverse flashes, hardware scroll and sleep.
package main

import (
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/display"
	"github.com/tuhde/Periph/go/periph/connection"
)

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	if err != nil {
		panic(err)
	}
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x3C"), 0, 8)
	if err != nil {
		panic(err)
	}

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x3C) → (*I2CConnection, error)
	if err != nil {
		panic(err)
	}
	defer conn.Close()

	lcd, err := display.NewSSD1315Full(conn, 0, 0, false, display.SSD1315IrefExternal) // Create SSD1315 driver, (conn, width=128, height=64, externalVCC=false, internalIref=display.SSD1315IrefExternal) → (*SSD1315Full, error)
	if err != nil {
		panic(err)
	}

	// --- Draw the border once ---
	// A one-pixel border around the 128 x 64 panel; the ball bounces inside it.
	lcd.Clear()                              // Clear framebuffer, ()
	lcd.DrawRect(0, 0, 128, 64, true, false) // Draw rectangle, (x, y, w, h, on, fill)
	if err := lcd.Show(); err != nil {       // Send framebuffer to the display, () → error
		panic(err)
	}

	// --- Bounce a 6 x 6 ball at about 20 frames per second ---
	// The ball is erased and redrawn in the framebuffer, then the frame is sent with Show().
	bx, by, dx, dy := 20, 12, 3, 2
	for frame := 0; frame < 200; frame++ {
		lcd.DrawRect(bx, by, 6, 6, false, true) // Draw rectangle, (x, y, w, h, on, fill)
		bx += dx
		by += dy
		if bx < 2 || bx > 120 {
			dx = -dx
			bx += 2 * dx
		}
		if by < 2 || by > 56 {
			dy = -dy
			by += 2 * dy
		}
		lcd.DrawRect(bx, by, 6, 6, true, true) // Draw rectangle, (x, y, w, h, on, fill)
		if err := lcd.Show(); err != nil {     // Send framebuffer to the display, () → error
			panic(err)
		}
		time.Sleep(50 * time.Millisecond)
	}

	// --- Fade the contrast down and back up ---
	// 255 -> 1 -> 255 in steps of 5 shows the full range of the segment drive current.
	for v := 255; v >= 1; v -= 5 {
		if err := lcd.SetContrast(uint8(v)); err != nil { // Set contrast, (value 0..255) → error
			panic(err)
		}
		time.Sleep(20 * time.Millisecond)
	}
	for v := 1; v <= 255; v += 5 {
		if err := lcd.SetContrast(uint8(v)); err != nil { // Set contrast, (value 0..255) → error
			panic(err)
		}
		time.Sleep(20 * time.Millisecond)
	}

	// --- Flash the inverse display twice ---
	for i := 0; i < 2; i++ {
		if err := lcd.SetInvert(true); err != nil { // Invert display, (on) → error
			panic(err)
		}
		time.Sleep(400 * time.Millisecond)
		if err := lcd.SetInvert(false); err != nil { // Invert display, (on) → error
			panic(err)
		}
		time.Sleep(400 * time.Millisecond)
	}

	// --- Hardware scroll ---
	// The scroll engine moves all eight pages right in the controller without re-sending any data;
	// RAM access is prohibited while it runs, so it is stopped before the next Show().
	if err := lcd.SetScrollHorizontal(true, 0, 7, 7, 0, 127); err != nil { // Set horizontal scroll, (right, startPage, endPage, interval 0..7, startCol, endCol) → error
		panic(err)
	}
	if err := lcd.ScrollStart(); err != nil { // Start scrolling, () → error
		panic(err)
	}
	time.Sleep(5 * time.Second)
	if err := lcd.ScrollStop(); err != nil { // Stop scrolling, () → error
		panic(err)
	}

	// A diagonal scroll moves one row vertically per step in addition.
	if err := lcd.SetScrollVertical(true, 0, 7, 7, 1, 1, 0, 127); err != nil { // Set diagonal scroll, (right, startPage, endPage, interval 0..7, rows 0..63, columns, startCol, endCol) → error
		panic(err)
	}
	if err := lcd.ScrollStart(); err != nil { // Start scrolling, () → error
		panic(err)
	}
	time.Sleep(5 * time.Second)
	if err := lcd.ScrollStop(); err != nil { // Stop scrolling, () → error
		panic(err)
	}

	// --- Fade and blink (SSD1315) ---
	// The fade engine dims the whole display without touching the RAM; off restores the RAM output.
	if err := lcd.SetFade(display.SSD1315FadeBlink, 4); err != nil { // Fade out / blink, (mode off|fade|blink, interval 0..15) → error
		panic(err)
	}
	time.Sleep(5 * time.Second)
	if err := lcd.SetFade(display.SSD1315FadeOff, 0); err != nil { // Fade out / blink, (mode off|fade|blink, interval 0..15) → error
		panic(err)
	}

	// --- Content-scroll marquee ---
	// ScrollContent moves the RAM content of the window (pages 2..5, columns 8..120) one column per call;
	// the bars are drawn once, the chip does the marching. The incoming column would be written at the edge by the caller.
	lcd.Clear()                              // Clear framebuffer, ()
	lcd.DrawRect(0, 0, 128, 64, true, false) // Draw rectangle, (x, y, w, h, on, fill)
	lcd.DrawRect(24, 16, 12, 32, true, true) // Draw rectangle, (x, y, w, h, on, fill)
	lcd.DrawRect(56, 16, 12, 32, true, true) // Draw rectangle, (x, y, w, h, on, fill)
	lcd.DrawRect(88, 16, 12, 32, true, true) // Draw rectangle, (x, y, w, h, on, fill)
	if err := lcd.Show(); err != nil {       // Send framebuffer to the display, () → error
		panic(err)
	}
	for i := 0; i < 40; i++ {
		if err := lcd.ScrollContent(false, 2, 5, 8, 120); err != nil { // Scroll RAM content one column, (right, startPage, endPage, startCol, endCol) → error
			panic(err)
		}
		time.Sleep(50 * time.Millisecond)
	}

	// --- Zoom ---
	// Zoom shows rows 0..31 on two display rows each and needs the alternative COM configuration.
	if err := lcd.SetComConfig(true, false); err != nil { // Set COM pin configuration, (alternative, remap) → error
		panic(err)
	}
	if err := lcd.SetZoom(true); err != nil { // Zoom in, (on) → error
		panic(err)
	}
	time.Sleep(2 * time.Second)
	if err := lcd.SetZoom(false); err != nil { // Zoom in, (on) → error
		panic(err)
	}

	// --- Power down ---
	// Sleep turns the display off; RAM and registers are kept.
	if err := lcd.Sleep(); err != nil { // Enter sleep, () → error
		panic(err)
	}
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
