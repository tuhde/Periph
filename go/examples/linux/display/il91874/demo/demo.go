//go:build linux && !tinygo

// IL91874 demo example — Linux host (Raspberry Pi).
//
// 320 x 300 B/W e-paper panel. Each refresh blocks for tens of seconds.
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17, BUSY=GPIO24.
package main

import (
	"fmt"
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
	busy, err := connection.NewGpioInputPin(24) // Create BUSY_N pin, (line=24) → (*GpioInputPin, error)
	must(err)
	conn, err := connection.NewDisplayConnectionHardwareSPI(0, 0, 4_000_000, dc, res, busy, connection.WireModeSimplex) // Create display connection, (bus, device, speedHz, dc, res, busy, wireMode)
	must(err)
	epd, err := display.NewIL91874Full(conn, 320, 300, 30*time.Second) // Create IL91874 driver, (conn, width=320, height=300, busyTimeout) → (*IL91874Full, error)
	must(err)

	// --- Compose the status card in the framebuffer ---
	// White page, a one-pixel black border inset by 4 px (a frame on the very edge is
	// hidden by the panel bezel) and a filled black header bar across the top 40 rows.
	epd.Clear(display.IL91874White)                           // Fill framebuffer, (color)
	epd.DrawRect(4, 4, 312, 292, display.IL91874Black, false) // Draw rectangle, (x, y, w, h, color, fill)
	epd.DrawRect(5, 5, 310, 40, display.IL91874Black, true)   // Draw rectangle, (x, y, w, h, color, fill)

	// --- Bar chart of eight readings ---
	// Axes first, then one filled bar per value; the tallest bar is an outline to flag the peak.
	epd.DrawLine(20, 270, 300, 270, display.IL91874Black) // Draw line, (x0, y0, x1, y1, color)
	epd.DrawLine(20, 70, 20, 270, display.IL91874Black)   // Draw line, (x0, y0, x1, y1, color)
	values := []int{30, 55, 80, 45, 120, 90, 60, 100}
	peak := 0
	for _, v := range values {
		if v > peak {
			peak = v
		}
	}
	for i, v := range values {
		epd.DrawRect(45+i*40, 270-v, 28, v, display.IL91874Black, v != peak) // Draw rectangle, (x, y, w, h, color, fill)
	}

	// --- Refresh and time it ---
	// Show blocks for the whole DTM1/DTM2/PON/DRF/POF sequence.
	start := time.Now()
	must(epd.Show()) // Refresh panel, () → error
	fmt.Println("refresh took", time.Since(start))

	// --- Save the image and power down ---
	// The panel keeps the picture without power; deep sleep stops the controller drawing current.
	must(epd.Sleep()) // Enter deep sleep, () → error
	must(conn.Close())
}
