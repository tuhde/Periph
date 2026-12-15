//go:build linux && !tinygo

// SX1272 demo — Linux host.
//
// Two-node round-trip link test.
//
// Hardware: two SX1272 boards, or one board and a second node that echoes every packet
// back. Both nodes use 868 MHz, SF7, 125 kHz, CR 4/5.
//
// The demo runs 10 exchanges: it checks that the channel is free, sends an incrementing
// 4-byte big-endian counter, then waits up to 1 s for the echo. It prints the round-trip
// time, RSSI and SNR of each exchange and the number of lost packets at the end.
//
// Regulation: +17 dBm exceeds the limit of some bands (14 dBm ERP in most of the EU
// 863-870 MHz band). Reduce the power and respect the duty cycle there.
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

	radio, err := comms.NewSX1272Full(conn, uint32(freq), true, nil) // Create SX1272 full driver, (connection, frequency_hz=860e6–1020e6, pa_boost=true, reset_pin=nil) → (*SX1272Full, error)
	if err != nil {
		panic(err)
	}
	// SF7 / 125 kHz / 4/5 keeps the airtime low so the round trip fits in a 1 s window.
	if err := radio.Configure(7, 125, 5, true, 0); err != nil { // Configure LoRa modem, (sf=7, bandwidth_khz=125, coding_rate=5, crc=true, implicit_length=0) → error
		panic(err)
	}

	const total = 10
	lost := 0
	for n := 0; n < total; n++ {
		busy, err := radio.ChannelActive() // Channel activity detection, () → (bool, error)
		if err != nil {
			panic(err)
		}
		if busy {
			fmt.Println("channel busy, skipping", n)
			lost++
			continue
		}
		tx := []byte{byte(n >> 24), byte(n >> 16), byte(n >> 8), byte(n)}
		t0 := time.Now()
		if err := radio.Send(tx); err != nil { // Send packet, (data=bytes 1–255 B) → error
			panic(err)
		}
		rx, err := radio.Receive(1000, false) // Receive single packet, (timeout_ms=1000, use_interrupt=false) → ([]byte, error)
		if err != nil {
			panic(err)
		}
		rtt := time.Since(t0).Milliseconds()
		if len(rx) == 4 && rx[0] == tx[0] && rx[1] == tx[1] && rx[2] == tx[2] && rx[3] == tx[3] {
			rssi, _ := radio.LastPacketRSSI() // Last packet RSSI, () → (float64 dBm, error)
			snr, _ := radio.LastPacketSNR()   // Last packet SNR, () → (float64 dB, error)
			fmt.Println("echo", n, "rtt ms", rtt, "rssi", rssi, "snr", snr)
		} else {
			lost++
			fmt.Println("no echo", n)
		}
		time.Sleep(200 * time.Millisecond)
	}
	fmt.Println("done: lost", lost, "of", total)
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
