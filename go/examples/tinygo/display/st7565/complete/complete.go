//go:build tinygo

// ST7565 complete example — TinyGo / Raspberry Pi Pico W.
//
// 128 x 64 monochrome LCD (EA DOGM128 or similar). Complete: every Full method (SetNLine / SetHighPower exist only on the ST7567 types).
// Wiring: SI=GP19 (SPI0 TX), SCL=GP18, CS1B=GP17, A0=GP20, RSTB=GP21.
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
	dc := connection.NewGpioOutputPin(machine.GP20)                                                                               // Create D/C# pin, (pin=GP20) → *GpioOutputPin
	res := connection.NewGpioOutputPin(machine.GP21)                                                                              // Create RES# pin, (pin=GP21) → *GpioOutputPin
	conn, err := connection.NewDisplayConnectionHardwareSPI(machine.SPI0, machine.GP17, dc, res, nil, connection.WireModeSimplex) // Create display connection, (spi, cs, dc, res, busy=nil, wireMode)
	must(err)
	lcd, err := display.NewST7565Full(conn, display.DefaultST7565Config()) // Create ST7565 driver, (conn, config) → (*ST7565Full, error)
	// width 128, height 64, column offset 4, bias 9, ratio 6.5, contrast 22
	must(err)

	lcd.Clear() // Clear framebuffer, ()
	// the panel is unchanged until Show()
	lcd.Fill(true)                           // Fill framebuffer, (on)
	lcd.Fill(false)                          // Fill framebuffer, (on)
	lcd.DrawRect(0, 0, 128, 64, true, false) // Draw rectangle, (x, y, w, h, on, fill)
	lcd.DrawLine(0, 0, 127, 63, true)        // Draw line, (x0, y0, x1, y1, on)
	lcd.DrawRect(10, 10, 30, 20, true, true) // Draw rectangle, (x, y, w, h, on, fill)
	lcd.SetPixel(64, 32, true)               // Set pixel, (x, y, on)
	lit := lcd.GetPixel(64, 32)              // Read framebuffer pixel, (x, y) → bool
	// reads the framebuffer, not the panel
	must(lcd.Blit(100, 16, []byte{0x3C, 0x42, 0x81, 0xA5, 0x81, 0xA5, 0x99, 0x42}, 1)) // Copy bitmap, (x, y multiple of 8, columns, heightPages) → error
	must(lcd.Show())                                                                   // Send framebuffer to the display, () → error
	time.Sleep(2 * time.Second)
	must(lcd.ShowPage(2))                   // Send one framebuffer page, (page 0..7) → error
	must(lcd.WriteIcons(make([]byte, 128))) // Write the icon line, (width bytes, bit 0 used) → error

	// Contrast: the ratio is the coarse control, the electronic volume the fine one.
	must(lcd.SetContrast(30))         // Set electronic volume, (value 0..63) → error
	must(lcd.SetRegulationRatio(6.0)) // Set regulator resistor ratio, (ratio 3.0..6.5 step 0.5) → error
	must(lcd.SetBias(7))              // Set LCD bias, (7 or 9) → error
	time.Sleep(time.Second)
	must(lcd.SetBias(9))              // Set LCD bias, (7 or 9) → error
	must(lcd.SetRegulationRatio(6.5)) // Set regulator resistor ratio, (ratio 3.0..6.5 step 0.5) → error
	must(lcd.SetContrast(22))         // Set electronic volume, (value 0..63) → error
	must(lcd.SetBooster(4))           // Set booster level, (4, 5 or 6) → error
	// on the ST7565R it must match the capacitor wiring
	must(lcd.SetPower(true, true, true)) // Power control, (booster, regulator, follower) → error

	// Display modes and orientation.
	must(lcd.SetInvert(true)) // Invert display, (on) → error
	time.Sleep(time.Second)
	must(lcd.SetInvert(false)) // Invert display, (on) → error
	must(lcd.SetAllOn(true))   // Force all pixels on, (on) → error
	time.Sleep(time.Second)
	must(lcd.SetAllOn(false))     // Force all pixels on, (on) → error
	must(lcd.SetFlip(true, true)) // Mirror display, (horizontal, vertical) → error
	// relative to the configured orientation
	time.Sleep(1500 * time.Millisecond)
	must(lcd.SetFlip(false, false)) // Mirror display, (horizontal, vertical) → error
	for line := uint8(0); line < 64; line += 2 {
		must(lcd.SetStartLine(line)) // Scroll the image up, (line 0..63) → error
		time.Sleep(50 * time.Millisecond)
	}
	must(lcd.SetStartLine(0)) // Scroll the image up, (line 0..63) → error

	// Power, maintenance and raw commands.
	must(lcd.SetDisplay(false)) // Display on/off, (on) → error
	time.Sleep(time.Second)
	must(lcd.SetDisplay(true)) // Display on/off, (on) → error
	must(lcd.Sleep())          // Enter power save, () → error
	// allow 250 ms before removing power
	time.Sleep(time.Second)
	must(lcd.Wake())    // Leave power save, () → error
	must(lcd.Refresh()) // Refresh the controller, () → error
	// software reset, every cached setting again, then the picture
	must(lcd.SendCommand(0xE3)) // Send raw command stream, (bytes...) → error
	// NOP
	// must(lcd.SetNLine(13))       // N-line inversion, (lines 0..32) — ST7567A types only
	// must(lcd.SetHighPower(true)) // High-power mode, (on) — ST7567A types only
	fmt.Println("pixel read back:", lit)
}
