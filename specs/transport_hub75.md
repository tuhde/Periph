# Transport Spec: HUB75

**Protocol:** HUB75 / HUB75E — 6 parallel RGB data lines + row address lines + CLK / LAT / OE, continuously refreshed by the controller (write-only)  
**Reference:** No single standard document; de-facto interface of the common RGB LED matrix panels (P2–P10 pitch). Shift-register driver behaviour per FM6126A, ICN2038S and DP3246 datasheets (not committed; transports live outside `datasheets/`). Implementation precedents: Raspberry Pi `rpi-rgb-led-matrix`, Pimoroni Interstate 75 (PIO), `ESP32-HUB75-MatrixPanel-DMA`, CircuitPython `rgbmatrix`.

## Overview

The HUB75 connection drives passive-matrix RGB LED panels. A panel has **no frame buffer and no controller**: its constant-current shift-register ICs only hold one row pair at a time, so the MCU must scan the panel continuously and generate the brightness levels itself by **binary code modulation (BCM)**. Unlike every other transport in this repository, `write()` therefore does not push bytes onto a bus once — the connection owns a **refresh engine** that keeps re-sending the current frame in the background until `close()`.

Consequences that shape the whole spec:

- **Refresh engine, not a byte pipe.** The caller hands over a complete frame with `write_frame()`; the connection converts it into BCM bit-planes and a refresh engine streams them to the panel with no further CPU work.
- **Hardware-assisted parallel output is mandatory.** A usable refresh needs a pixel clock of roughly 10–20 MHz on 6+ lines in lockstep, which only PIO + DMA, I²S/LCD_CAM + DMA, or an equivalent peripheral delivers. Bit-banged GPIO (userspace Linux, interpreted languages) cannot — see [Platform Support](#platform-support).
- **Write-only.** Panels have no return channel. There is no `read`.
- **Chip drivers sit on top.** The connection handles the electrical protocol (shift, latch, row addressing, BCM, blanking); a panel chip driver (category `led`) provides geometry defaults, driver-IC initialisation, pixel mapping/scan quirks and drawing helpers.

**Compatible hardware:** standard HUB75 / HUB75E panels (64×32, 64×64, 32×16, 128×64 and chained combinations) with 74HC595-style or FM6126A / ICN2038S / DP3246 column drivers and 74HC138 / ABCDE row decode. Out of scope: HUB08 (different pinout, single-colour or 2-colour), HUB12, serpentine/zig-zag chains wired outside the standard daisy chain, and ESP32-HUB75 *adapter-board-specific* options (buttons, SD slot, etc.).

## Protocol

### Pins

| Pin | Direction | Mandatory | Idle state | Function |
|-----|-----------|-----------|------------|----------|
| R1, G1, B1 | MCU → panel | Yes | LOW | Colour bits of the pixel in the **upper** half of the panel |
| R2, G2, B2 | MCU → panel | Yes | LOW | Colour bits of the pixel in the **lower** half of the panel |
| A, B, C | MCU → panel | Yes | LOW | Row address bits 0–2 |
| D | MCU → panel | For ≥1/16 scan (height ≥ 32) | LOW | Row address bit 3 |
| E | MCU → panel | For 1/32 scan (height = 64 on 1/32 panels, HUB75E) | LOW | Row address bit 4 |
| CLK | MCU → panel | Yes | LOW | Shift clock; data sampled on rising edge |
| LAT (STB) | MCU → panel | Yes | LOW | Latch: pulsed HIGH after a row's shift to move the shift register into the output register |
| OE (BLANK) | MCU → panel | Yes | HIGH (**outputs off**) | Output enable, **active LOW**. Its LOW time sets the brightness of a bit-plane |

Pin order requirement: `R1 G1 B1 R2 G2 B2` must be **6 consecutive GPIOs** on platforms that use a PIO/DMA/parallel peripheral to write them in one operation (see per-platform notes). The address lines and CLK/LAT/OE may be anywhere unless the platform note says otherwise (e.g. PIO side-set wants `CLK` and `LAT` consecutive).

### Scan Geometry

A panel with height `H` and scan rate 1/S addresses `S` row pairs: row `r` (0 ≤ r < S) lights panel row `r` (via R1/G1/B1) and panel row `r + H/2` (via R2/G2/B2) at the same time. The number of address lines is `log2(S)`:

| Panel height | Typical scan | `S` | Address lines |
|--------------|--------------|-----|---------------|
| 16 | 1/8 | 8 | A–C |
| 32 | 1/16 | 16 | A–D |
| 64 | 1/32 | 32 | A–E |

The connection derives `S = height / 2` and enables exactly `log2(S)` address pins. Panels with other scan/pixel-mapping schemes (e.g. 1/4 scan P10 outdoor modules) are a chip-driver concern: the driver remaps pixels into the frame layout this transport expects before calling `write_frame()`.

### Row Cycle

One refresh of one bit-plane of one row pair:

1. OE HIGH (outputs off)
2. Shift `width × chain` pixels: per pixel, drive R1 G1 B1 R2 G2 B2 for this bit-plane, then CLK HIGH→LOW (data setup ≥ 5 ns before the CLK rising edge, hold ≥ 5 ns; CLK high/low ≥ 20 ns, i.e. up to 25 MHz)
3. Set address lines to this row pair (do this while OE is HIGH; the 74HC138 decode glitches while A–E change)
4. Pulse LAT HIGH for ≥ 20 ns, then LOW
5. OE LOW for the duration `t_plane = base_time × 2^p` (bit-plane `p`, p = 0 for the least-significant bit), then back to HIGH

The next row pair's shift (step 2) may run while OE is still LOW for the previous one — most engines overlap them (the shift register is separate from the output register) so OE-on time is limited only by the plane weight, not by the shift time. This is what makes DMA-driven engines efficient.

### Binary Code Modulation

Colour depth `bit_depth` (default 8 bits/channel input, `bit_depth` planes after gamma/quantisation, default 6–8 depending on panel size and CPU/DMA bandwidth). Each output plane `p` is displayed for a time proportional to `2^p`, so total perceived brightness equals the binary value. To avoid visible flicker the **plane 0 base time and the shift time for one row must not exceed the refresh budget**:

```
refresh_hz ≈ clock_hz / (width × chain × S × planes_equivalent)
```

where `planes_equivalent ≈ bit_depth + slack` because shifting happens once per plane per row. Reference figures (all-planes, 8-bit, 1/16 scan, 64×32 panel, 20 MHz clock): ~380 Hz; chaining ×4 (256×32) drops to ~95 Hz. The engine must report an error rather than silently run below `min_refresh_hz` (see [Error Handling](#error-handling)).

### Driver-IC Initialisation

Most generic panels use plain shift registers and need no initialisation. Panels with **FM6126A / FM6127 / ICN2038S / DP3246** column drivers power up with their internal registers cleared (very dim or blank output, ghosting) and require two configuration words shifted in once at start-up, using LAT pulses held high for a specific number of the final CLK cycles. The connection provides a hook for this; the chip driver supplies the register words. Exact register values and latch counts are **not fixed in this spec** — each panel-driver chip spec (category `led`) lists them from its datasheet and passes them as `driver_init: [(register_word, latch_clocks), ...]`.

Sequence per word: OE HIGH; shift `width × chain` pixels of data in the word's bit pattern across all six data lines; assert LAT HIGH during the last `latch_clocks` CLK cycles; LAT LOW. Repeat for each word, then start the normal refresh.

## Interface Contract

The connection is write-only; a frame is replaced atomically.

| Operation | Parameters | Returns | Notes |
|-----------|------------|---------|-------|
| `init` | config (see below) | — | Claim the pins and peripheral(s), allocate the plane buffers, run `driver_init` if given, start the refresh engine (panel shows black until the first `write_frame`) |
| `write_frame` | `data: bytes` | — | Replace the displayed frame. `data` is row-major, **3 bytes per pixel in R, G, B order**, 8 bits per channel, `width × chain × height × 3` bytes long. Converts to BCM planes (applying gamma and brightness) into the **back** buffer, then swaps at the next frame boundary (no tearing). Blocks only until the swap request is queued unless the back buffer is still in use |
| `set_brightness` | `level: int` (0–255) | — | Global brightness. Applied by scaling the OE low-time of every plane (no re-conversion needed); takes effect at the next frame boundary |
| `clear` | — | — | Equivalent to `write_frame` of an all-zero buffer, without needing the caller to allocate one |
| `wait_frame` | — | — | Block until the most recently submitted frame is on the panel (swap done) |
| `close` | — | — | Stop the refresh engine, drive OE HIGH (outputs off) and all other lines LOW, release pins/peripheral/memory |

`write_frame` does not retain a reference to the caller's buffer: it copies/converts it, so the caller may reuse it immediately after return.

## Configuration Parameters

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `width` | int | 64 | Pixels per panel, horizontal |
| `height` | int | 32 | Pixels per panel, vertical (16, 32, 64) |
| `chain` | int | 1 | Panels daisy-chained horizontally; total frame width is `width × chain` |
| `pins` | struct | — | Platform-native pin set: `r1 g1 b1 r2 g2 b2 a b c [d] [e] clk lat oe`. Layout constraints in [Pins](#pins) |
| `clock_hz` | int | 10 000 000 | Shift clock, up to 25 MHz. Lower for long chains / cheap panels (ghosting, colour smear) |
| `bit_depth` | int | 8 | BCM planes per channel, 1–10 |
| `gamma` | float | 2.2 | Gamma applied during frame→plane conversion (1.0 = linear) |
| `brightness` | int | 255 | Initial global brightness (0–255) |
| `min_refresh_hz` | int | 100 | Lower bound the engine verifies against its own estimate at `init`; `0` disables the check |
| `driver_init` | list | none | Panel-IC init words, see [Driver-IC Initialisation](#driver-ic-initialisation) |

The unit for all rates is hertz; no non-SI units appear anywhere in this transport.

## Error Handling

Implementations raise or return an error (per the repository's connection error-handling spec, `specs/feature_connection_error_handling.md`) for:

| Condition | When |
|-----------|------|
| Invalid geometry | `init`: `height` not in {16, 32, 64}, `width`/`chain` < 1, or `width × chain` not supported by the plane buffer |
| Invalid pins | `init`: non-consecutive `R1…B2` where the platform requires it, missing `D`/`E` for the chosen height, pin already claimed |
| Refresh too slow | `init`: the estimated refresh rate for the given geometry, `clock_hz` and `bit_depth` is below `min_refresh_hz` |
| Out of memory | `init`: plane buffers (see below) cannot be allocated |
| Bad frame size | `write_frame`: `len(data)` ≠ `width × chain × height × 3` |
| Not initialised / closed | any operation before `init` or after `close` |

**Memory budget** (double-buffered planes, 1 byte per shifted pixel column per plane per row pair, 6 data bits + overhead): `2 × S × bit_depth × width × chain` bytes. A 64×32 panel at 8 planes is `2 × 16 × 8 × 64 = 16 384` bytes; 128×64 chained ×2 at 8 planes is `2 × 32 × 8 × 256 = 131 072` bytes. Platforms with less RAM must lower `bit_depth` or `chain`.

## Platform Support

| Platform | Support | Mechanism |
|----------|---------|-----------|
| C++ Pico SDK | **Yes** | PIO state machine + chained DMA channels |
| C++ ESP-IDF | **Yes** | ESP32-S3: `esp_lcd` LCD_CAM i80 bus + DMA. ESP32: I²S parallel mode + DMA |
| C++ Arduino | **Yes (ESP32 family only)** | Same peripheral code as ESP-IDF (Arduino-ESP32 is built on IDF). Other Arduino cores: not supported |
| Rust ESP32-S3 | **Yes** | `esp-hal` LCD_CAM parallel output + DMA. Chip-specific; not generic over `embedded-hal` (no parallel-bus trait exists) |
| MicroPython | **Yes (RP2 port only)** | `rp2.StateMachine` PIO program + `rp2.DMA`. Raises on other ports |
| CircuitPython | **Yes** | Wraps the core `rgbmatrix` + `framebufferio` modules (RP2040, ESP32-S2/S3, SAMD51, nRF52840, STM32F4); `write_frame` blits into the framebuffer |
| Go TinyGo | Deferred | RP2040 PIO via `piolib`; follow-up once the Pico SDK and MicroPython engines have fixed the PIO program |
| C++ Zephyr | Deferred | RP2350 (`rpi_pico2`) via the PIO driver + DMA; follow-up |
| C++ STM32Cube | Deferred | F411: timer-triggered DMA to `GPIOx->BSRR`/`ODR`; small panels only |
| C++ Linux GCC | Deferred / bridge | Needs memory-mapped GPIO registers, an isolated CPU core and root, as `rpi-rgb-led-matrix`; the GPIO character-device ioctl path is ~100× too slow. Not part of this transport — see [Out of Scope](#out-of-scope) |
| Python Linux, Node.js/Node-RED, JVM, Go Linux, Rust Linux | **No** | No deterministic µs-timing and no DMA path to GPIO from userspace; repository rule forbids cgo / native helper libraries. A 64×32 panel at 8 planes would refresh around 5 Hz and visibly flicker |

### Per-platform notes

**Pico SDK.** One PIO program with side-set: data pins `R1…B2` as `out` base (6 pins), `CLK` and `LAT` as 2 side-set pins; the row-pair loop pushes `[plane_header][width×chain pixel words]` words from a DMA channel chain (data DMA triggers a control DMA that reloads the next row pair), so the CPU does no work in steady state. OE is driven by a second state machine (or a PWM slice) so plane time can be changed independently. Clock = PIO clock divider of `sys_clk / (2 × clock_hz)`. RP2040 and RP2350 both supported; pin groups must be contiguous.

**ESP-IDF.** ESP32-S3: LCD_CAM i80 bus with `bus_width = 8`, `dc_gpio` = unused; the 6 data + CLK map to `data_gpio_nums[]`/`wr_gpio_num`; LAT and OE ride on the two spare i80 data lines (pre-composed into each pixel word) so no extra timing is needed. ESP32 (non-S3): I²S0 in parallel LCD mode, 16-bit width with the same trick. Frame→plane conversion writes DMA-capable internal SRAM (or PSRAM for large chains, with reduced `clock_hz`). Double buffering: two plane sets, `write_frame` fills the back set and flips the DMA descriptor chain at the end of the frame (descriptor link swap).

**Rust ESP32-S3.** Same hardware route as ESP-IDF via `esp-hal` `LcdCam` + `DmaTxBuf`. Not generic over `embedded-hal`: the connection struct is parameterised over the `esp-hal` peripheral/pin types. Other targets in the workspace (Linux) do not get this connection.

**MicroPython (RP2).** PIO program written in `@rp2.asm_pio` assembly equal to the Pico SDK program; frame→plane conversion in a `@micropython.viper` function to hit the required speed (a 64×32 frame ≈ 6 144 plane bytes); DMA loop via `rp2.DMA` with `ctrl` chaining. Raises `NotImplementedError` on ports without `rp2`.

**CircuitPython.** `write_frame` copies into the `bitmaptools`/`displayio.Bitmap` behind `framebufferio.FramebufferDisplay(rgbmatrix.RGBMatrix(...), auto_refresh=True)`. The core module refreshes from a timer ISR, so the wrapper's `wait_frame` is a no-op returning after the next `refresh()` call. Gamma and `bit_depth` map onto `RGBMatrix(bit_depth=…)`; settings the core module cannot honour (`clock_hz`, `min_refresh_hz`) are accepted and ignored with documented behaviour.

### Out of Scope

- **Linux hosts driving HUB75 directly.** If a Linux-hosted target (Python, Node-RED, JVM, Go) needs panel output, the right design is a separate **matrix-bridge** transport: a Pico / ESP32 running the engine above as firmware, fed frames over UART or SPI (using the existing `UARTConnection` / `SPIConnection`). That is a follow-up transport, not part of HUB75.
- Hardware features of adapter boards (level shifters, buttons, SD slots).
- HUB08, HUB12 and non-HUB75 LED-bar controllers.

## Sigrok Decoder

Decoder id `hub75` decodes the raw logic lines directly (no stacking): channels `clk`, `lat`, `oe`, `r1 g1 b1 r2 g2 b2` and optional `a b c d e`. It annotates each CLK rising edge as one pixel column (six-bit value `R1G1B1R2G2B2`), each LAT pulse as a row-pair end, address changes as `row N`, and OE LOW intervals as plane windows with their duration. Because BCM planes carry one bit per colour, the Python output stage accumulates per-row/per-plane bits into 8-bit-per-channel pixel values (weighted by the OE LOW time ratio rounded to the nearest power of two) and emits a `frame` record per full scan of all row pairs. Conformance checks use it to verify geometry, address sequence and refresh rate from a capture.

## Implementation Checklist

Tick each box as the item is committed. The PR may not be opened until every box is ticked.

### C++
- [ ] `cpp/src/connection/HUB75Connection.h` — Doxygen `/** @brief */` on class and every public method
- [ ] `cpp/src/connection/HUB75Connection.cpp`
- [ ] `cpp/src/connection/HUB75ConnectionMock.h` — records submitted frames, for chip-driver unit tests
- [ ] `cpp/src/connection/HUB75ConnectionPicoSDK.h` — Doxygen (header-only, PIO + DMA)
- [ ] `cpp/src/connection/HUB75ConnectionESPIDF.h` — Doxygen (header-only, LCD_CAM / I²S)
- [ ] Arduino (ESP32 only) include shim for the ESP-IDF implementation
- [ ] Tests (Pico SDK)
- [ ] Tests (ESP-IDF)
- [ ] Tests (Arduino ESP32)

### Python
- [ ] `python/periph/connection/hub75_micropython.py` — Google-style docstring on class and every public method (RP2 only)
- [ ] `python/periph/connection/hub75_circuitpython.py` — Google-style docstring on class and every public method
- [ ] `python/periph/connection/hub75_mock.py`
- [ ] Tests (MicroPython)
- [ ] Tests (CircuitPython)

### Rust
- [ ] `rust/periph/src/connection/hub75.rs` — `//!` module doc + `///` on every `pub` item (ESP32-S3 target only; mock available on all targets)
- [ ] Tests (ESP32-S3)

### Sigrok
- [ ] Decoder `sigrok/hub75/__init__.py` — module docstring describing signal channels and annotations
- [ ] Decoder `sigrok/hub75/pd.py` — annotates pixel columns, row/plane windows and frames; produces `OUTPUT_ANN` and `OUTPUT_PYTHON` (see `specs/sigrok_annotations.md`)
- [ ] Sample capture in `sigrok/tests/hub75/`

### Deferred (not part of the first implementation PR)
- [ ] Go TinyGo (RP2040 PIO)
- [ ] C++ Zephyr (RP2350 PIO)
- [ ] C++ STM32Cube (F411 timer-DMA)
- [ ] Matrix-bridge transport for Linux hosts (separate transport spec)
