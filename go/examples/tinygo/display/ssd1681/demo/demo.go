//go:build tinygo

// SSD1681 demo example — TinyGo / Raspberry Pi Pico W.
//
// Waveshare 1.54inch e-Paper (B/C) V2 (200 x 200). Each refresh blocks for several seconds.
// Wiring: DIN=GP19 (SPI0 TX), CLK=GP18 (SPI0 SCK), CS=GP17, DC=GP20, RST=GP21, BUSY=GP22.
package main

import (
	"fmt"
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
	dc := connection.NewGpioOutputPin(machine.GP20)                                                                                // Create D/C# pin, (pin=GP20) → *GpioOutputPin
	res := connection.NewGpioOutputPin(machine.GP21)                                                                               // Create RES# pin, (pin=GP21) → *GpioOutputPin
	busy := connection.NewGpioInputPin(machine.GP22)                                                                               // Create BUSY pin, (pin=GP22) → *GpioInputPin
	conn, err := connection.NewDisplayConnectionHardwareSPI(machine.SPI0, machine.GP17, dc, res, busy, connection.WireModeSimplex) // Create display connection, (spi, cs, dc, res, busy, wireMode)
	must(err)
	conn.SetResetTiming(10*time.Millisecond, 10*time.Millisecond)      // Set reset timing, (pulse, settle)
	epd, err := display.NewSSD1681Full(conn, 200, 200, 30*time.Second) // Create SSD1681 driver, (conn, width=200, height=200, busyTimeout) → (*SSD1681Full, error)
	must(err)
	// --- Compose the status card in the framebuffer ---
	// White page with a one-pixel black border and a red header bar across the top 30 rows.
	epd.Clear(display.SSD1681White)                           // Fill framebuffer, (color)
	epd.DrawRect(0, 0, 200, 200, display.SSD1681Black, false) // Draw rectangle, (x, y, w, h, color, fill)
	epd.DrawRect(0, 0, 200, 30, display.SSD1681Red, true)     // Draw rectangle, (x, y, w, h, color, fill)

	// --- Bar chart of six values ---
	// Axes first, then one filled bar per value.
	epd.DrawLine(14, 185, 190, 185, display.SSD1681Black) // Draw line, (x0, y0, x1, y1, color)
	epd.DrawLine(14, 40, 14, 185, display.SSD1681Black)   // Draw line, (x0, y0, x1, y1, color)
	for i, v := range []int{60, 110, 80, 170, 140, 95} {
		epd.DrawRect(20+i*24, 240-v, 16, v, display.SSD1681Black, true) // Draw rectangle, (x, y, w, h, color, fill)
	}

	// --- First full update ---
	// Show writes both RAM planes and blocks until BUSY goes low again.
	start := time.Now()
	must(epd.Show()) // Refresh panel, () → error
	fmt.Println("show took", time.Since(start))

	// --- Change one bar and rewrite only its columns ---
	// ShowRegion sends only that window to RAM; the waveform is still a full one,
	// so the whole panel flashes.
	epd.DrawRect(80, 40, 20, 145, display.SSD1681White, true) // Draw rectangle, (x, y, w, h, color, fill)
	epd.DrawRect(80, 155, 20, 30, display.SSD1681Black, true) // Draw rectangle, (x, y, w, h, color, fill)
	start = time.Now()
	must(epd.ShowRegion(80, 40, 20, 145)) // Write a RAM window and refresh, (x, y, w, h) → error
	fmt.Println("ShowRegion took", time.Since(start))
	start = time.Now()
	must(epd.WaitBusy(30 * time.Second)) // Wait for BUSY low, (timeout) → error
	fmt.Println("BUSY wait took", time.Since(start))

	// --- Keep the image, power down ---
	// The picture stays without power; deep sleep stops the controller drawing current.
	must(epd.Sleep(true)) // Enter deep sleep, (retainRAM) → error
	must(conn.Close())
}
