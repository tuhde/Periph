//go:build linux && !tinygo

// SX1272 hardware test — Linux host.
//
// Prints PASS/FAIL per check and ends with the standard ===DONE: ... === line.
//
// Checks that do not need a peer radio (version, configure, frequency validation,
// time on air, send, CAD, sleep/standby) always run. A receive that times out is a
// pass: the RX path is only exercised end to end when a second radio transmits on
// the same frequency.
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
		fmt.Fprintln(os.Stderr, "SPI_BUS:", err)
		os.Exit(2)
	}
	device, err := strconv.Atoi(envOr("SPI_DEVICE", "0"))
	if err != nil {
		fmt.Fprintln(os.Stderr, "SPI_DEVICE:", err)
		os.Exit(2)
	}
	freq, err := strconv.ParseUint(envOr("SX1272_FREQUENCY_HZ", "868000000"), 10, 32)
	if err != nil {
		fmt.Fprintln(os.Stderr, "SX1272_FREQUENCY_HZ:", err)
		os.Exit(2)
	}

	conn, err := connection.NewSPIConnection(bus, device, 0, 5_000_000, nil, nil)
	if err != nil {
		fmt.Fprintln(os.Stderr, "connection:", err)
		os.Exit(2)
	}
	defer conn.Close()

	chip, err := comms.NewSX1272Full(conn, uint32(freq), true, nil)
	if err != nil {
		fmt.Fprintln(os.Stderr, "new:", err)
		os.Exit(2)
	}

	passed, failed := 0, 0
	check := func(label string, cond bool) {
		if cond {
			fmt.Println("PASS", label)
			passed++
		} else {
			fmt.Println("FAIL", label)
			failed++
		}
	}

	ver, err := chip.Version()
	check("version == 0x22", err == nil && ver == 0x22)

	check("configure", chip.Configure(7, 125, 5, true, 0) == nil)
	check("time_on_air sf7", chip.TimeOnAir(10) > 0.0412 && chip.TimeOnAir(10) < 0.0413)
	check("set_frequency", chip.SetFrequency(868_500_000) == nil)
	check("set_frequency out of range rejected", chip.SetFrequency(100_000_000) != nil)
	check("set_tx_power", chip.SetTxPower(14, nil) == nil)
	check("set_preamble_length", chip.SetPreambleLength(8) == nil)
	check("set_sync_word", chip.SetSyncWord(0x12) == nil)
	check("set_invert_iq", chip.SetInvertIQ(false, false) == nil)

	check("standby", chip.Standby() == nil)
	check("send", chip.Send([]byte("test123")) == nil)

	_, err = chip.Receive(200, false)
	check("receive polling", err == nil)

	_, err = chip.ChannelActive()
	check("channel_active completes", err == nil)

	check("receive_continuous", chip.ReceiveContinuous() == nil)
	time.Sleep(50 * time.Millisecond)
	_, err = chip.ReadPacket()
	check("read_packet", err == nil)
	_, err = chip.RSSI()
	check("rssi", err == nil)
	check("stop_receive", chip.StopReceive() == nil)

	check("sleep", chip.Sleep() == nil)
	check("wake", chip.Standby() == nil)

	fmt.Printf("===DONE: %d passed, %d failed===\n", passed, failed)
	if failed > 0 {
		os.Exit(1)
	}
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
