//go:build linux && !tinygo

// SX1272 minimal example — Linux host.
//
// Constructs the driver at 868 MHz, then sends a "hello" packet and listens for
// an answer every 2 seconds.
package main

import (
	"fmt"
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/comms"
	"github.com/tuhde/Periph/go/periph/connection"
)

func main() {
	bus, err := strconv.Atoi(envOr("SPI_BUS", "0"))
	if err != nil {
		panic(err)
	}
	device, err := strconv.Atoi(envOr("SPI_DEVICE", "0"))
	if err != nil {
		panic(err)
	}
	freq, err := strconv.ParseUint(envOr("SX1272_FREQUENCY_HZ", "868000000"), 10, 32)
	if err != nil {
		panic(err)
	}

	conn, err := connection.NewSPIConnection(bus, device, 0, 5_000_000, nil, nil) // Create SPI connection, (bus=0, device=0, mode=0, max_speed=5 MHz, int_pin=nil) → (*SPIConnection, error)
	if err != nil {
		panic(err)
	}
	defer conn.Close()

	radio, err := comms.NewSX1272Minimal(conn, uint32(freq), true) // Create SX1272 driver, (connection, frequency_hz=860e6–1020e6, pa_boost=true) → (*SX1272Minimal, error)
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
		fmt.Println("sent; received", len(pkt), "bytes")
		time.Sleep(2 * time.Second)
	}
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
