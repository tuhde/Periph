//go:build linux && !tinygo

// SSD1675A demo example — Linux host (Raspberry Pi).
//
// SSD1675A / IL3897 e-paper panel (160 x 296). Each refresh blocks for several seconds.
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17, BUSY=GPIO24.
// CS# is framed by the kernel spidev driver, so it is released between a command and its data.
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
	busy, err := connection.NewGpioInputPin(24) // Create BUSY pin, (line=24) → (*GpioInputPin, error)
	must(err)
	conn, err := connection.NewDisplayConnectionHardwareSPI(0, 0, 4_000_000, dc, res, busy, connection.WireModeSimplex) // Create display connection, (bus, device, speedHz, dc, res, busy, wireMode)
	must(err)
	conn.SetResetTiming(10*time.Millisecond, 10*time.Millisecond)       // Set reset timing, (pulse, settle)
	epd, err := display.NewSSD1675AFull(conn, 160, 296, 30*time.Second) // Create SSD1675A driver, (conn, width=160, height=296, busyTimeout) → (*SSD1675AFull, error)
	must(err)
	// --- Compose the status card in the framebuffer ---
	// White page with a one-pixel black border and a red header bar across the top 30 rows.
	epd.Clear(display.SSD1675AWhite)                           // Fill framebuffer, (color)
	epd.DrawRect(0, 0, 160, 296, display.SSD1675ABlack, false) // Draw rectangle, (x, y, w, h, color, fill)
	epd.DrawRect(0, 0, 160, 30, display.SSD1675ARed, true)     // Draw rectangle, (x, y, w, h, color, fill)

	// --- Bar chart of six values ---
	// Axes first, then one filled bar per value.
	epd.DrawLine(12, 240, 156, 240, display.SSD1675ABlack) // Draw line, (x0, y0, x1, y1, color)
	epd.DrawLine(12, 50, 12, 240, display.SSD1675ABlack)   // Draw line, (x0, y0, x1, y1, color)
	for i, v := range []int{60, 110, 80, 170, 140, 95} {
		epd.DrawRect(20+i*24, 240-v, 16, v, display.SSD1675ABlack, true) // Draw rectangle, (x, y, w, h, color, fill)
	}

	// --- First full update ---
	// Show writes both RAM planes and blocks until BUSY goes low again.
	start := time.Now()
	must(epd.Show()) // Refresh panel, () → error
	fmt.Println("show took", time.Since(start))

	// --- Change one bar and rewrite only its columns ---
	// ShowRegion sends only that window to RAM; the waveform is still a full one,
	// so the whole panel flashes.
	epd.DrawRect(68, 50, 16, 190, display.SSD1675AWhite, true) // Draw rectangle, (x, y, w, h, color, fill)
	epd.DrawRect(68, 200, 16, 40, display.SSD1675ABlack, true) // Draw rectangle, (x, y, w, h, color, fill)
	start = time.Now()
	must(epd.ShowRegion(68, 50, 16, 190)) // Write a RAM window and refresh, (x, y, w, h) → error
	fmt.Println("ShowRegion took", time.Since(start))
	start = time.Now()
	must(epd.WaitBusy(30 * time.Second)) // Wait for BUSY low, (timeout) → error
	fmt.Println("BUSY wait took", time.Since(start))

	// --- Keep the image, power down ---
	// The picture stays without power; deep sleep stops the controller drawing current.
	must(epd.Sleep(true)) // Enter deep sleep, (retainRAM) → error
	must(conn.Close())
}
