//go:build tinygo

// PCD8544 complete example — TinyGo / Raspberry Pi Pico W.
//
// 84 x 48 Nokia 5110 LCD module. Complete: every Full method - drawing, contrast, modes, power-down.
// Wiring: DIN=GP19 (SPI0 TX), CLK=GP18, CE=GP17, DC=GP20, RST=GP21.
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
	lcd, err := display.NewPCD8544Full(conn, display.DefaultPCD8544Config()) // Create PCD8544 driver, (conn, config) → (*PCD8544Full, error)
	// contrast 60 (0..90), bias 3 (0..7), temperature coefficient 0 (0..3)
	must(err)

	// Contrast troubleshooting: blank screen → VOP too low, solid black → too high; adjust
	// contrast first, then bias (many Nokia modules use bias 4).

	// Framebuffer drawing: everything is composed in RAM and sent with Show().
	lcd.Clear() // Clear framebuffer, ()
	// the panel is unchanged until Show()
	lcd.Fill(true)                          // Fill framebuffer, (on)
	lcd.Fill(false)                         // Fill framebuffer, (on)
	lcd.DrawRect(0, 0, 84, 48, true, false) // Draw rectangle, (x, y, w, h, on, fill)
	lcd.DrawLine(0, 0, 83, 47, true)        // Draw line, (x0, y0, x1, y1, on)
	lcd.DrawRect(6, 6, 20, 14, true, true)  // Draw rectangle, (x, y, w, h, on, fill)
	lcd.SetPixel(42, 24, true)              // Set pixel, (x, y, on)
	lit := lcd.GetPixel(42, 24)             // Read framebuffer pixel, (x, y) → bool
	// reads the framebuffer, not the panel
	icon := []byte{0x3C, 0x42, 0x81, 0xA5, 0x81, 0xA5, 0x99, 0x42}
	must(lcd.Blit(60, 16, icon, 1)) // Copy bitmap, (x, y multiple of 8, columns, heightPages) → error
	must(lcd.Show())                // Send framebuffer to the display, () → error
	time.Sleep(2000 * time.Millisecond)
	must(lcd.ShowPage(2)) // Send one framebuffer bank, (page 0..5) → error
	// cheaper partial update of 8 rows

	// LCD drive: contrast (VOP) first, bias second.
	must(lcd.SetContrast(70)) // Set LCD voltage VOP, (value 0..90) → error
	// VLCD = 3.06 V + VOP * 0.06 V; 0 switches the generator off
	time.Sleep(1000 * time.Millisecond)
	must(lcd.SetContrast(60)) // Set LCD voltage VOP, (value 0..90) → error
	must(lcd.SetBias(4))      // Set bias system, (bias 0..7) → error
	// 1/(11 - bias)
	time.Sleep(1000 * time.Millisecond)
	must(lcd.SetBias(3))            // Set bias system, (bias 0..7) → error
	must(lcd.SetTempCoefficient(2)) // Set VLCD temperature coefficient, (tc 0..3) → error
	// about 1, 9, 17, 24 mV/K
	must(lcd.SetTempCoefficient(0)) // Set VLCD temperature coefficient, (tc 0..3) → error

	// Display modes.
	must(lcd.SetInvert(true)) // Invert display, (on) → error
	// RAM is unchanged
	time.Sleep(1000 * time.Millisecond)
	must(lcd.SetInvert(false)) // Invert display, (on) → error
	must(lcd.SetAllOn(true))   // Force all segments on, (on) → error
	// RAM is kept
	time.Sleep(1000 * time.Millisecond)
	must(lcd.SetAllOn(false))   // Force all segments on, (on) → error
	must(lcd.SetDisplay(false)) // Display on/off, (on) → error
	// off blanks the panel; RAM and settings are kept
	time.Sleep(1000 * time.Millisecond)
	must(lcd.SetDisplay(true)) // Display on/off, (on) → error

	// Power, maintenance and raw commands.
	must(lcd.Sleep()) // Enter power-down, () → error
	// blanks and zeroes the display RAM, keeps the framebuffer
	time.Sleep(1000 * time.Millisecond)
	must(lcd.Wake()) // Leave power-down, () → error
	// rewrites the RAM from the framebuffer
	must(lcd.Refresh()) // Reset and restore the controller, () → error
	// hardware reset, every cached setting, the picture
	must(lcd.SendCommand(0x00)) // Send raw command bytes, (bytes...) → error
	// NOP; leave the basic instruction set selected
	println("pixel read back:", lit)
}
