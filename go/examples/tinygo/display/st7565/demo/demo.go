//go:build tinygo

// ST7565 demo example — TinyGo / Raspberry Pi Pico W.
//
// 128 x 64 monochrome LCD (EA DOGM128 or similar). Demo: bouncing ball, contrast sweep, inversion, rotation, scroll and power save.
// Wiring: SI=GP19 (SPI0 TX), SCL=GP18, CS1B=GP17, A0=GP20, RSTB=GP21.
package main

import (
	"machine"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/display"
	"github.com/tuhde/Periph/go/periph/connection"
)

func must(err error) {
	if err != nil {
		panic(err)
	}
}

func main() {
	must(machine.SPI0.Configure(machine.SPIConfig{
		SCK:       machine.GP18,
		SDO:       machine.GP19,
		SDI:       machine.GP16,
		Frequency: 4_000_000,
		Mode:      0,
	}))
	dc := connection.NewGpioOutputPin(machine.GP20)                                                                               // Create D/C# pin, (pin=GP20) → *GpioOutputPin
	res := connection.NewGpioOutputPin(machine.GP21)                                                                              // Create RES# pin, (pin=GP21) → *GpioOutputPin
	conn, err := connection.NewDisplayConnectionHardwareSPI(machine.SPI0, machine.GP17, dc, res, nil, connection.WireModeSimplex) // Create display connection, (spi, cs, dc, res, busy=nil, wireMode)
	must(err)
	lcd, err := display.NewST7565Full(conn, display.DefaultST7565Config()) // Create ST7565 driver, (conn, config) → (*ST7565Full, error)
	// width 128, height 64, column offset 4, bias 9, ratio 6.5, contrast 22
	must(err)

	// --- Bounce a ball inside a border for 10 s at about 10 frames per second ---
	// LCDs respond slowly, so a higher frame rate would only smear the ball.
	lcd.Clear()                              // Clear framebuffer, ()
	lcd.DrawRect(0, 0, 128, 64, true, false) // Draw rectangle, (x, y, w, h, on, fill)
	bx, by, dx, dy := 20, 12, 3, 2
	for i := 0; i < 100; i++ {
		lcd.DrawRect(bx, by, 6, 6, false, true) // Draw rectangle, (x, y, w, h, on, fill)
		if bx+dx < 1 || bx+dx > 121 {
			dx = -dx
		}
		if by+dy < 1 || by+dy > 57 {
			dy = -dy
		}
		bx, by = bx+dx, by+dy
		lcd.DrawRect(bx, by, 6, 6, true, true) // Draw rectangle, (x, y, w, h, on, fill)
		must(lcd.Show())                       // Send framebuffer to the display, () → error
		time.Sleep(100 * time.Millisecond)
	}

	// --- Sweep the contrast 16 steps below and above the start value and back ---
	start := 22
	for i := 0; i <= 64; i++ {
		offset := i - 32
		if i <= 16 {
			offset = -i
		} else if i > 48 {
			offset = 64 - i
		}
		must(lcd.SetContrast(uint8(min(max(start+offset, 0), 63)))) // Set electronic volume, (value 0..63) → error
		time.Sleep(80 * time.Millisecond)
	}

	// --- Invert twice, rotate by 180° and back ---
	for i := 0; i < 2; i++ {
		must(lcd.SetInvert(true)) // Invert display, (on) → error
		time.Sleep(400 * time.Millisecond)
		must(lcd.SetInvert(false)) // Invert display, (on) → error
		time.Sleep(400 * time.Millisecond)
	}
	must(lcd.SetFlip(true, true)) // Mirror display, (horizontal, vertical) → error
	time.Sleep(1500 * time.Millisecond)
	must(lcd.SetFlip(false, false)) // Mirror display, (horizontal, vertical) → error
	time.Sleep(1500 * time.Millisecond)

	// --- Hardware scroll, then power save ---
	// The start line moves the picture inside the controller, no data is sent again.
	for i := 0; i < 128; i++ {
		line := i
		if i >= 64 {
			line = 127 - i
		}
		must(lcd.SetStartLine(uint8(line))) // Scroll the image up, (line 0..63) → error
		time.Sleep(30 * time.Millisecond)
	}
	must(lcd.Sleep()) // Enter power save, () → error
}
