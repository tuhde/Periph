//go:build linux && !tinygo

// SSD1315 minimal example — Linux host.
//
// 0.96" 128 x 64 OLED module (SSD1315) on /dev/i2c-N. Wiring: SDA=GPIO2, SCL=GPIO3 (Raspberry Pi), VCC = 3V3 (the module generates the OLED supply with the SSD1315 charge pump);
// address 0x3C (SA0 = low) or 0x3D (SA0 = high). Minimal use: a border and a diagonal on the 128 x 64 panel.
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

	lcd, err := display.NewSSD1315Minimal(conn, 0, 0, false, display.SSD1315IrefExternal) // Create SSD1315 driver, (conn, width=128, height=64, externalVCC=false, internalIref=display.SSD1315IrefExternal) → (*SSD1315Minimal, error)
	if err != nil {
		panic(err)
	}

	lcd.Clear() // Clear framebuffer, ()
	for x := 0; x < 128; x++ {
		lcd.SetPixel(x, 0, true)   // Set pixel, (x 0..127, y 0..63, on)
		lcd.SetPixel(x, 63, true)  // Set pixel, (x 0..127, y 0..63, on)
		lcd.SetPixel(x, x/2, true) // Set pixel, (x 0..127, y 0..63, on)
	}
	for y := 0; y < 64; y++ {
		lcd.SetPixel(0, y, true)   // Set pixel, (x 0..127, y 0..63, on)
		lcd.SetPixel(127, y, true) // Set pixel, (x 0..127, y 0..63, on)
	}
	if err := lcd.Show(); err != nil { // Send framebuffer to the display, () → error
		panic(err)
	}
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
