//go:build tinygo

// SH1107 minimal example — TinyGo / Raspberry Pi Pico W.
//
// 1.5" 128 x 128 OLED module (SH1107) on machine.I2C1 with GP4 = SDA and GP5 = SCL, VCC = 3V3;
// address 0x3C (SA0 = VSS) or 0x3D (SA0 = VDD1). Minimal use: a border and a diagonal on the 128 x 128 panel.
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
	lcd, err := display.NewSH1107Minimal(conn, 0, 0, true)   // Create SH1107 driver, (conn, width=128, height=128, internalDCDC=true) → (*SH1107Minimal, error)
	if err != nil {
		panic(err)
	}

	lcd.Clear() // Clear framebuffer, ()
	for x := 0; x < 128; x++ {
		lcd.SetPixel(x, 0, true)   // Set pixel, (x 0..127, y 0..127, on)
		lcd.SetPixel(x, 127, true) // Set pixel, (x 0..127, y 0..127, on)
		lcd.SetPixel(x, x/2, true) // Set pixel, (x 0..127, y 0..127, on)
	}
	for y := 0; y < 128; y++ {
		lcd.SetPixel(0, y, true)   // Set pixel, (x 0..127, y 0..127, on)
		lcd.SetPixel(127, y, true) // Set pixel, (x 0..127, y 0..127, on)
	}
	if err := lcd.Show(); err != nil { // Send framebuffer to the display, () → error
		panic(err)
	}
}
