//go:build linux && !tinygo

// SSD1327 minimal example — Linux host.
//
// 1.5" 128 x 128 16-gray OLED module (SSD1327) on /dev/i2c-N. Wiring: SDA=GPIO2, SCL=GPIO3 (Raspberry Pi), VCC = 3V3;
// address 0x3C (SA0 = VSS) or 0x3D (SA0 = VCI). Minimal use: a gray ramp, a border and a diagonal.
package main

import (
	"os"
	"strconv"

	"github.com/tuhde/Periph/go/periph/chips/display"
	"github.com/tuhde/Periph/go/periph/connection"
)

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	if err != nil {
		panic(err)
	}
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x3C"), 0, 8)
	if err != nil {
		panic(err)
	}

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x3C) → (*I2CConnection, error)
	if err != nil {
		panic(err)
	}
	defer conn.Close()

	lcd, err := display.NewSSD1327Minimal(conn, 0, 0, 0x00) // Create SSD1327 driver, (conn, width=128, height=128, remap=0x00) → (*SSD1327Minimal, error)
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

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
