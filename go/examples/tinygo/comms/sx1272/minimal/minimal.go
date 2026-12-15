//go:build tinygo

// SX1272 minimal example — TinyGo / Raspberry Pi Pico W.
//
// Constructs the driver at 868 MHz, then sends a "hello" packet and listens for
// an answer every 2 seconds.
package main

import (
	"time"

	"machine"

	"github.com/tuhde/Periph/go/periph/chips/comms"
	"github.com/tuhde/Periph/go/periph/connection"
)

func main() {
	spi := machine.SPI0
	if err := spi.Configure(machine.SPIConfig{
		Frequency: 5_000_000,
		SCK:       machine.GP18,
		SDO:       machine.GP19,
		SDI:       machine.GP16,
		Mode:      0,
	}); err != nil {
		panic(err)
	}

	conn := connection.NewSPIConnection(spi, machine.GP17, nil, nil) // Create SPI connection, (spi, cs=GP17, int_pin=nil) → (*SPIConnection)
	freq := uint32(868_000_000)

	radio, err := comms.NewSX1272Minimal(conn, freq, true) // Create SX1272 driver, (connection, frequency_hz=860e6–1020e6, pa_boost=true) → (*SX1272Minimal, error)
	if err != nil {
		panic(err)
	}
	// SF7, 125 kHz, CR 4/5, CRC on, +17 dBm on PA_BOOST

	for {
		if err := radio.Send([]byte("hello")); err != nil { // Send packet, (data=bytes 1–255 B) → error
			panic(err)
		}
		// STDBY → fill FIFO → TX → wait TxDone → STDBY
		pkt, err := radio.Receive(2000) // Receive single packet, (timeout_ms=2000) → ([]byte, error)
		if err != nil {
			panic(err)
		}
		// nil on timeout or payload CRC error
		println("sent; received", len(pkt), "bytes")
		time.Sleep(2 * time.Second)
	}
}
