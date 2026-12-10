//go:build tinygo

// SSD1327 minimal example — TinyGo / Raspberry Pi Pico W.
//
// 1.5" 128 x 128 16-gray OLED module (SSD1327) on machine.I2C1 with GP4 = SDA and GP5 = SCL, VCC = 3V3;
// address 0x3C (SA0 = VSS) or 0x3D (SA0 = VCI). Minimal use: a gray ramp, a border and a diagonal.
package main

import (
	"machine"

	"github.com/tuhde/Periph/go/periph/chips/display"
	"github.com/tuhde/Periph/go/periph/connection"
)

func main() {
	i2c := machine.I2C1
	if err := i2c.Configure(machine.I2CConfig{
		SDA:       machine.GP4,
		SCL:       machine.GP5,
		Frequency: 400_000,
	}); err != nil {
		panic(err)
	}

	conn := connection.NewI2CConnection(i2c, 0x3C, nil, nil) // Create I2C connection, (i2c, addr=0x3C) → (*I2CConnection)
	lcd, err := display.NewSSD1327Minimal(conn, 0, 0, 0x00)  // Create SSD1327 driver, (conn, width=128, height=128, remap=0x00) → (*SSD1327Minimal, error)
	if err != nil {
		panic(err)
	}

	lcd.Clear(0) // Clear framebuffer, (gray 0..15)
	for x := 0; x < 128; x++ {
		for y := 8; y < 24; y++ {
			lcd.SetPixel(x, y, byte(x>>3)) // Set pixel, (x 0..127, y 0..127, gray 0..15)
		}
		lcd.SetPixel(x, 0, 15)   // Set pixel, (x 0..127, y 0..127, gray 0..15)
		lcd.SetPixel(x, 127, 15) // Set pixel, (x 0..127, y 0..127, gray 0..15)
		lcd.SetPixel(x, x, 10)   // Set pixel, (x 0..127, y 0..127, gray 0..15)
	}
	for y := 0; y < 128; y++ {
		lcd.SetPixel(0, y, 15)   // Set pixel, (x 0..127, y 0..127, gray 0..15)
		lcd.SetPixel(127, y, 15) // Set pixel, (x 0..127, y 0..127, gray 0..15)
	}
	must(lcd.Show()) // Send framebuffer to the display, () → error
}

func must(err error) {
	if err != nil {
		panic(err)
	}
}
