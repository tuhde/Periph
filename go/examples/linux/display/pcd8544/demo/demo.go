//go:build linux && !tinygo

// PCD8544 demo example — Linux host (Raspberry Pi).
//
// 84 x 48 Nokia 5110 LCD module. Demo: bouncing ball, contrast sweep, inversion and power-down.
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CE=GPIO8 (CE0), DC=GPIO25, RST=GPIO17.
package main

import (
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
	dc, err := connection.NewGpioOutputPin(25) // Create D/C# pin, (line=25) → (*GpioOutputPin, error)
	must(err)
	res, err := connection.NewGpioOutputPin(17) // Create RES# pin, (line=17) → (*GpioOutputPin, error)
	must(err)
	conn, err := connection.NewDisplayConnectionHardwareSPI(0, 0, 4_000_000, dc, res, nil, connection.WireModeSimplex) // Create display connection, (bus, device, speedHz, dc, res, busy=nil, wireMode)
	must(err)
	lcd, err := display.NewPCD8544Full(conn, display.DefaultPCD8544Config()) // Create PCD8544 driver, (conn, config) → (*PCD8544Full, error)
	// contrast 60 (0..90), bias 3 (0..7), temperature coefficient 0 (0..3)
	must(err)

	// --- Bounce a ball inside a border for 10 s at about 5 frames per second ---
	// This LCD responds slowly, so a higher frame rate would only smear the ball.
	lcd.Clear()                             // Clear framebuffer, ()
	lcd.DrawRect(0, 0, 84, 48, true, false) // Draw rectangle, (x, y, w, h, on, fill)
	bx, by, dx, dy := 10, 8, 3, 2
	for frame := 0; frame < 50; frame++ {
		lcd.DrawRect(bx, by, 4, 4, false, true) // Draw rectangle, (x, y, w, h, on, fill)
		if bx+dx < 1 || bx+dx > 79 {
			dx = -dx
		}
		if by+dy < 1 || by+dy > 43 {
			dy = -dy
		}
		bx += dx
		by += dy
		lcd.DrawRect(bx, by, 4, 4, true, true) // Draw rectangle, (x, y, w, h, on, fill)
		must(lcd.Show())                       // Send framebuffer to the display, () → error
		time.Sleep(200 * time.Millisecond)
	}

	// --- Sweep the contrast 10 steps below to 10 steps above the start value and back ---
	const start = 60
	for i := 0; i <= 40; i++ {
		offset := 40 - i
		if i <= 10 {
			offset = -i
		} else if i <= 30 {
			offset = i - 20
		}
		must(lcd.SetContrast(max(0, min(90, start+offset)))) // Set LCD voltage VOP, (value 0..90) → error
		time.Sleep(150 * time.Millisecond)
	}

	// --- Invert twice, then power down with a blank RAM ---
	for i := 0; i < 2; i++ {
		must(lcd.SetInvert(true)) // Invert display, (on) → error
		time.Sleep(400 * time.Millisecond)
		must(lcd.SetInvert(false)) // Invert display, (on) → error
		time.Sleep(400 * time.Millisecond)
	}
	must(lcd.Sleep()) // Enter power-down, () → error
	must(conn.Close())
}
