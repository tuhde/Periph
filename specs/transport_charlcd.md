# Transport Spec: Character LCD (`CharLcdConnection`)

**Protocol:** HD44780 register interface (RS + 8-bit instruction / data), write-only, carried over one of three links: a PCF8574 I²C backpack, a 4-bit parallel bus on GPIOs, or the native I²C interface of HD44780-compatible controllers  
**Reference:** `datasheets/display/hd44780.pdf` (HD44780U, ADE-207-272, parallel timing and 4-bit initialization), `datasheets/display/aip31068.pdf` and `datasheets/display/rw1063.pdf` (I²C control byte); PCF8574 port behaviour per `specs/io_expander/pcf8574.md`

## Overview

The HD44780 instruction set is the same whether the eight bits reach the controller over four GPIOs, through an I²C port expander soldered to the back of the module, or over the controller's own I²C interface. `CharLcdConnection` is that seam: it delivers **one instruction byte or one data byte** (selected by RS) to the controller and owns everything link-specific (nibble splitting, E strobes, I²C control bytes, the interface-width reset sequence, the backlight line). The chip driver (`specs/display/hd44780.md`) owns the instruction set and the execution-time waits and accepts a `CharLcdConnection`, never a bus, pin or expander.

| Implementation | Built on | `interface_bits` | Backlight |
|----------------|----------|------------------|-----------|
| `PCF8574CharLcdConnection` | an I²C `Connection` addressed to the expander | 4 | expander output (default P3) |
| `ParallelCharLcdConnection` | `OutputPin`s: RS, E, D4–D7, optional backlight | 4 | optional `OutputPin` |
| `I2CCharLcdConnection` | an I²C `Connection` addressed to the controller (AIP31068, RW1063, ST7032) | 8 | none |

All three are built only on `Connection` and `OutputPin`, so they are written **once per language** and work on every platform that has those two.

**Out of scope:** reading (busy flag, DDRAM/CGRAM read-back) — R/W is held low and the driver waits fixed times instead; 8-bit parallel; the 3-wire / SPI serial modes of AIP31068, RW1063 and SPLC780D; modules with two E lines (40 × 4).

## Protocol

### Parallel 4-bit (Parallel link)

| Pin | Direction | Mandatory | Function |
|-----|-----------|-----------|----------|
| RS | MCU → LCD | Yes | low = instruction, high = data |
| E | MCU → LCD | Yes | the controller latches D4–D7 on the **falling** edge; idle low |
| D4–D7 | MCU → LCD | Yes | high nibble first, then low nibble |
| R/W | — | tie to GND | never driven; a floating or high R/W makes the LCD drive the bus |
| D0–D3 | — | leave open | unused in 4-bit mode |
| Backlight | MCU → transistor | No | on = high; never drive the LED from the pin directly |

Per nibble: set RS and D4–D7, wait ≥ 1 µs, E high, wait ≥ 1 µs, E low, wait ≥ 1 µs. This covers the 2.7 V figures (enable width ≥ 450 ns, cycle ≥ 1000 ns, address setup ≥ 60 ns, data setup ≥ 195 ns).

A 5 V module accepts 3.3 V logic on its inputs (V_IH ≥ 2.2 V at V_CC 4.5–5.5 V), and because R/W is grounded no 5 V signal comes back to the MCU.

### PCF8574 backpack

The expander's eight outputs replace the GPIOs. Each byte written to the PCF8574 sets all eight pins; several bytes in one I²C transaction are latched one after another.

| Expander pin | Default signal |
|--------------|----------------|
| P0 | RS |
| P1 | R/W (always written 0) |
| P2 | E |
| P3 | backlight (1 = on) |
| P4–P7 | D4–D7 |

The mapping is configurable (`rs`, `rw`, `e`, `backlight`, `d4`, `d5`, `d6`, `d7`, each a bit number 0–7), because a few backpacks are wired differently. Addresses: `0x20–0x27` (PCF8574, default `0x27` with A0–A2 open) or `0x38–0x3F` (PCF8574A, `0x3F`).

One instruction or data byte is **one I²C write transaction**. With `h` / `l` = the expander byte carrying RS, the backlight bit and the high / low nibble, E = 0:

```
[ h (only if RS differs from the previous byte), h|E, h, l|E, l ]
```

The leading `h` gives RS its setup time before E rises. Data may change together with the rising edge of E, because it is sampled on the falling edge, one full I²C byte (≥ 22 µs at 400 kHz) later.

### Native I²C (AIP31068, RW1063, ST7032)

One I²C write per byte: `[control, value]`, with `control = 0x00` for an instruction and `0x40` for data (bit 7 `Co` = 0: last control byte; bit 6 = RS / A0). The connection never sends more than one value per transaction, so the bus alone never has to meet the controller's execution time. ≤ 400 kHz.

| Controller | 7-bit address |
|------------|---------------|
| AIP31068 | `0x3E` |
| RW1063 | `0x3C–0x3F` (SA1, SA0) |
| ST7032 (`specs/display/st7032.md`) | `0x3E` |

## Interface Contract

| Operation | Parameters | Returns | Notes |
|-----------|------------|---------|-------|
| `write` | `value: byte`, `rs: bool` | — | one instruction (`rs` false) or data (`rs` true) byte; **does not wait** for execution |
| `reset_interface` | — | — | power-up wait and interface-width synchronisation (below); called once by the driver before Function Set |
| `interface_bits` | — | `int` | 4 or 8; the driver copies it into the Function Set `DL` bit |
| `set_backlight` | `on: bool` | — | takes effect at once; ignored where there is no backlight line |
| `has_backlight` | — | `bool` | |
| `delay_us` | `us` | — | block for at least `us` µs; longer where the host cannot sleep that precisely |
| `delay_ms` | `ms` | — | |
| `close` | — | — | releases what the connection itself created; injected connections and pins stay with the caller |

`write`, `read` and `write_read` of the base `Connection` are not part of this interface.

Language naming follows the existing connection classes: Python `charlcd_base.py`, `charlcd_pcf8574.py`, `charlcd_parallel.py`, `charlcd_i2c.py`, `charlcd_mock.py`; C++ `CharLcdConnection.h` plus one header per implementation; Node.js `connection/charlcd_*.js`; Rust a `CharLcdBus` trait with implementations generic over `embedded_hal` `I2c`, `OutputPin` and `DelayNs`; Go `charlcd.go` (no build tags needed); JVM `CharLcdConnection` in `periph-connection`. A **mock** recording `(rs, value)` pairs, backlight changes and delays is part of the transport in every language.

### `reset_interface`

**4-bit links** (HD44780U figure 24, "Initializing by Instruction"). The nibbles are single E strobes with RS low, not byte writes:

1. Set the lines idle (E low, R/W low, backlight as last set); wait 50 ms (≥ 40 ms after V_CC reaches 2.7 V)
2. Strobe nibble `0x3`; wait 5 ms (≥ 4.1 ms)
3. Strobe nibble `0x3`; wait 150 µs (≥ 100 µs)
4. Strobe nibble `0x3`; wait 150 µs
5. Strobe nibble `0x2` (switch to 4-bit); wait 150 µs

The sequence also recovers a controller left half-way through a byte by a reset of the MCU alone.

A PCF8574 powers up with all outputs high (E and R/W included), so the PCF8574 link writes the idle state before step 1.

**8-bit link:** wait 50 ms only.

## Implementation Checklist

Implemented together with `specs/display/hd44780.md`, in every language:

- [ ] `CharLcdConnection` base / trait / interface
- [ ] `PCF8574CharLcdConnection`
- [ ] `ParallelCharLcdConnection`
- [ ] `I2CCharLcdConnection`
- [ ] Mock connection
- [ ] Unit tests of the three links against the I²C mock and recording output pins: exact byte / pin sequences, the RS-change byte, `reset_interface` nibbles and waits, backlight bit preserved across writes
