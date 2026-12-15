//go:build tinygo

// SX1272 hardware test — TinyGo / Raspberry Pi Pico W.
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
		fmt.Printf("FAIL spi_configure: %v\n", err)
		fmt.Println("===DONE: 0 passed, 1 failed===")
		return
	}

	conn := connection.NewSPIConnection(spi, machine.GP17, nil, nil)
	chip, err := comms.NewSX1272Full(conn, 868_000_000, true, nil)
	if err != nil {
		fmt.Printf("FAIL new: %v\n", err)
		fmt.Println("===DONE: 0 passed, 1 failed===")
		return
	}

	passed, failed := 0, 0
	check := func(label string, cond bool) {
		if cond {
			fmt.Printf("PASS %s\n", label)
			passed++
		} else {
			fmt.Printf("FAIL %s\n", label)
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
}
