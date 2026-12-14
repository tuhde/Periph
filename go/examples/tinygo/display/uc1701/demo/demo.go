//go:build tinygo

// UC1701 demo example — TinyGo / Raspberry Pi Pico W.
//
// 102 x 64 monochrome LCD (EA DOGS102). Demo: bouncing ball, contrast sweep, inversion, rotation, scroll and power save.
// Wiring: SDA=GP19 (SPI0 TX), SCK=GP18, CS0=GP17, CD=GP20, RST=GP21.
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
	lcd, err := display.NewUC1701Full(conn, display.DefaultUC1701Config()) // Create UC1701 driver, (conn, config) → (*UC1701Full, error)
	// width 102, height 64, column offset 30, bias 9, ratio 7, contrast 16
	must(err)

	// --- Bounce a ball inside a border for 10 s at about 10 frames per second ---
	// LCDs respond slowly, so a higher frame rate would only smear the ball.
	lcd.Clear()                              // Clear framebuffer, ()
	lcd.DrawRect(0, 0, 102, 64, true, false) // Draw rectangle, (x, y, w, h, on, fill)
	bx, by, dx, dy := 20, 12, 3, 2
	for i := 0; i < 100; i++ {
		lcd.DrawRect(bx, by, 6, 6, false, true) // Draw rectangle, (x, y, w, h, on, fill)
		if bx+dx < 1 || bx+dx > 95 {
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
	start := 16
	for i := 0; i <= 64; i++ {
		offset := i - 32
		if i <= 16 {
			offset = -i
		} else if i > 48 {
			offset = 64 - i
		}
		must(lcd.SetContrast(uint8(min(max(start+offset, 0), 37)))) // Set electronic volume, (value 0..63) → error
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
