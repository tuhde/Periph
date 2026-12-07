# Transport Spec: HUB75

**Protocol:** HUB75 / HUB75E — 6 parallel RGB data lines + row address lines + CLK / LAT / OE, continuously refreshed by the controller (write-only)  
**Reference:** No single standard document; de-facto interface of the common RGB LED matrix panels (P2–P10 pitch). Shift-register driver behaviour per FM6126A, ICN2038S and DP3246 datasheets (not committed; transports live outside `datasheets/`). Implementation precedents: Raspberry Pi `rpi-rgb-led-matrix`, Pimoroni Interstate 75 (PIO), `ESP32-HUB75-MatrixPanel-DMA`, CircuitPython `rgbmatrix`.

## Overview

The HUB75 connection drives passive-matrix RGB LED panels. Each LED is only on or off (1 bit per channel, 8 colours); the six data lines carry two such pixels at once, and all further shades come from timing. A panel has **no frame buffer and no controller**: its constant-current shift-register ICs only hold one row pair at a time, so the MCU must scan the panel continuously and generate the brightness levels itself by **binary code modulation (BCM)**. Unlike every other transport in this repository, a write therefore does not push bytes onto a bus once — the connection owns a **refresh engine** that keeps re-sending the current frame in the background until `close()`.

Consequences that shape the whole spec:

- **Refresh engine, not a byte pipe.** The caller hands over a complete frame with `write_frame()`; the connection converts it into BCM bit-planes and a refresh engine streams them to the panel with no further CPU work.
- **Hardware-assisted parallel output is mandatory.** A usable refresh needs a pixel clock of roughly 10–20 MHz on 6+ lines in lockstep, which only PIO + DMA, I²S/LCD_CAM + DMA, or an equivalent peripheral delivers. Bit-banged GPIO (userspace Linux, interpreted languages) cannot — see [Platform Support](#platform-support).
- **Write-only.** Panels have no return channel. There is no `read`.
- **Connection and panel are separate.** The connection holds the wiring and the engine (shift, latch, row addressing, BCM, blanking, colour conversion). Everything known about the panels, and how the user has arranged them, belongs to the panel driver (`specs/led/hub75_panel.md`), which passes it to the connection in `start()`.

**Compatible hardware:** standard HUB75 / HUB75E panels (64×32, 64×64, 32×16, 128×64 and chained combinations) with 74HC595-style or FM6126A / ICN2038S column drivers and binary row decode (74HC138 or equivalent on A–E). DP3246 and other ICs that need a non-standard latch during normal refresh are not covered until a panel spec has confirmed their timing. Out of scope: HUB08 (different pinout, single-colour or 2-colour), HUB12, panels with shift-register (AB) or direct one-line-per-row addressing, and ESP32-HUB75 *adapter-board-specific* options (buttons, SD slot, etc.).

## Protocol

### Connector

2×8 pin IDC header, input side:

| Pin | Signal | Pin | Signal |
|-----|--------|-----|--------|
| 1 | R1 | 2 | G1 |
| 3 | B1 | 4 | GND |
| 5 | R2 | 6 | G2 |
| 7 | B2 | 8 | E (GND on panels without E) |
| 9 | A | 10 | B |
| 11 | C | 12 | D |
| 13 | CLK | 14 | LAT |
| 15 | OE | 16 | GND |

Some 1/32 scan panels carry E on pin 4 instead of pin 8. Check the panel before wiring.

### Electrical

- Panel inputs are 5 V logic. Drive them through a 5 V buffer with TTL input thresholds (74HCT245 or 74AHCT245). Direct 3.3 V drive works with some panels but is outside this spec.
- The panel LEDs have their own 5 V supply connector. Size the supply from the panel datasheet; never power a panel from the MCU board. Connect the grounds of MCU, buffer and panel supply.

### Pins

| Pin | Direction | Mandatory | Idle state | Function |
|-----|-----------|-----------|------------|----------|
| R1, G1, B1 | MCU → panel | Yes | LOW | Colour bits for the **upper** data half |
| R2, G2, B2 | MCU → panel | Yes | LOW | Colour bits for the **lower** data half |
| A | MCU → panel | Yes | LOW | Row address bit 0 |
| B, C, D, E | MCU → panel | As many as `log2(scan)` requires | LOW | Row address bits 1–4 |
| CLK | MCU → panel | Yes | LOW | Shift clock; data sampled on the rising edge (falling edge with `invert_clk`) |
| LAT (STB) | MCU → panel | Yes | LOW | Pulsed HIGH to move the shift register into the output register |
| OE (BLANK) | MCU → panel | Yes | HIGH (**outputs off**) | Output enable, **active LOW** |

GPIO layout constraints depend on the platform:

| Platform | Constraint |
|----------|------------|
| RP2040 / RP2350 | `R1 G1 B1 R2 G2 B2` consecutive; `LAT = CLK + 1`; address lines consecutive from A |
| ESP32 / ESP32-S3 | None (GPIO matrix) |
| CircuitPython | Whatever the core `rgbmatrix` module requires on that board |

### Scan Geometry

`scan` (symbol `S`) is the number of row addresses; the panel is a 1/S scan panel. It defaults to `height / 2`, the standard case. `S` must be 2, 4, 8, 16 or 32 and must divide `height / 2`. The connection uses exactly `log2(S)` address lines.

With `m = height / (2 × S)`, each row address shifts `L = width × chain × m` columns. For standard panels `m = 1`.

### Frame Layout

A frame is `L` columns × `2S` rows in **electrical coordinates**, which is always `width × chain × height` pixels:

- Row `y < S` is shifted out on R1/G1/B1 at row address `y`.
- Row `y ≥ S` is shifted out on R2/G2/B2 at row address `y − S`.
- Column `x = 0` is shifted first.

For standard panels (`m = 1`) this is the logical row-major image. For other panels (for example 1/4 scan outdoor modules) the panel driver permutes logical pixels into this layout before calling `write_frame()`.

### Row Cycle

One **slot** displays one bit-plane `p` of one row address. The shift register is separate from the output register, so the next slot's data is shifted while the current one is displayed. Between two slots:

1. OE HIGH (outputs off)
2. Set the address lines to the row of the data about to be latched
3. Pulse LAT HIGH for ≥ 20 ns, then LOW
4. OE LOW for the on-time of that data

The address lines change only while OE is HIGH. OE stays HIGH for at least `blanking_ns` in total across steps 1–4 to suppress ghosting. Data setup and hold around the sampling CLK edge are ≥ 5 ns; CLK high and low times are ≥ 20 ns (`clock_hz` ≤ 25 MHz).

### Binary Code Modulation

Plane `p` (0 = least significant, `D = bit_depth` planes) is lit for `base × 2^p` clock periods, so the total on-time is proportional to the pixel's level. `base` is not configured: `start` chooses the **largest integer `base ≥ 1` for which the refresh rate is still at least `min_refresh_hz`**, which gives the most brightness for the requested refresh rate. If even `base = 1` is too slow, `start` fails.

All times below are in clock periods (`1 / clock_hz`, where `clock_hz` here and below is the effective clock, `min(clock_hz, max_clock_hz)`). `B = ceil(blanking_ns × 1e-9 × clock_hz)`. The refresh rate is `clock_hz / T_frame`. `T_frame` depends on how the engine generates OE.

**Separate OE generator** (RP2040 / RP2350 PIO): OE timing is independent of the shift.

```
T_frame = S × Σ(p = 0 … D−1) max(L, base × 2^p + B)
```

**OE inside the pixel stream** (ESP32 / ESP32-S3): one transmission lasts `L` periods and can light for at most `L − B`. Let `k` be the largest plane index below `D` with `base × 2^k ≤ L − B` (`base ≤ L − B` is required). Planes up to `k` use one transmission with an OE window of `base × 2^p`. Plane `p > k` repeats its transmission `2^(p−k)` times with a window of `base × 2^k` each.

```
T_frame = S × L × (k + 1 + Σ(p = k+1 … D−1) 2^(p−k))
```

A transmission needs one blank word for the address change and one for LAT, so the stream engine uses `B = max(B, 2)`. A transmission displays the data latched at the end of the previous one, so its OE window and address bits belong to that earlier data. Sending the planes of one row address in ascending order lets the repeats of a plane above `k` reuse its buffer, because its predecessor has the same window and row. Whatever the engine, every plane's on-time must keep the exact binary weight and appear with the correct row address.

Reference values with `D = 8`, `min_refresh_hz = 100`, `blanking_ns = 400`:

| Frame | `S` | `clock_hz` | Separate OE: `base`, refresh | OE in stream: `base`, refresh |
|-------|-----|------------|------------------------------|-------------------------------|
| 64×32 | 16 | 10 MHz | 24, 101 Hz | 15, 150 Hz |
| 64×32 | 16 | 20 MHz | 48, 102 Hz | 28, 153 Hz |
| 256×32 | 16 | 20 MHz | 47, 100 Hz | 31, 144 Hz |
| 64×64 | 32 | 10 MHz | 11, 106 Hz | 7, 144 Hz |
| 256×64 | 32 | 20 MHz | 21, 103 Hz | 15, 128 Hz |

These are computed from the formulas, not measured. Very short on-times (a few clock periods) may be shorter than a panel's drivers can reproduce, which shows as uneven dark levels; lower `bit_depth` or `min_refresh_hz` in that case.

**Brightness** scales every on-time: `on(p) = round(base × 2^p × brightness / 255)` (for the stream engine, apply this to each transmission's window). `T_frame` does not change. Low brightness therefore loses precision in the lowest planes.

### Colour Conversion and Dithering

`write_frame` converts each 8-bit input value `v` of colour `c` (R, G, B) to a level `q` in `0 … M`, `M = 2^D − 1`, using the `gamma` and `gain` of that colour and of the panel the pixel is on (see [Colour Correction](#colour-correction)). The reference is defined in integer steps of 1/32 level so that all implementations produce identical planes:

```
X_c[v] = floor(32 × M × gain_c × (v / 255)^gamma_c + 0.5)   # one 256-entry table per colour, built at start

dither = "none":     q = (X_c[v] + 16) >> 5
dither = "ordered":  q = (X_c[v] + 2 × T[y mod 4][x mod 4] + 1) >> 5
```

`T` is the 4×4 Bayer matrix:

```
 0   8   2  10
12   4  14   6
 3  11   1   9
15   7  13   5
```

`x` and `y` are frame (electrical) coordinates, and all three channels use the same threshold. Bit `p` of `q` goes into plane `p`.

Ordered dithering is spatial and static: the same input always gives the same planes, so a still image does not flicker. It costs no extra memory. It matters mostly at the dark end, where gamma 2.2 rounds many inputs to black:

| `bit_depth` | `none`: inputs that give black | `ordered`: inputs that give a fully black 4×4 cell |
|-------------|--------------------------------|----------------------------------------------------|
| 8 | 0–14 | 0–3 |
| 6 | 0–27 | 0–5 |

It can show as a fine regular pattern. On panels whose panel driver remaps pixels, the pattern follows the electrical coordinates and may look irregular on screen.

Test vectors (`gamma = 2.2`, `gain = 1`; "ordered" gives the number of pixels per level in one uniform 4×4 cell):

| `D` | `v` | `X_c[v]` | `none` | `ordered` |
|-----|-----|--------|--------|-----------|
| 8 | 10 | 7 | 0 | 12 × 0, 4 × 1 |
| 8 | 15 | 16 | 1 | 8 × 0, 8 × 1 |
| 8 | 64 | 390 | 12 | 13 × 12, 3 × 13 |
| 8 | 255 | 8160 | 255 | 16 × 255 |
| 6 | 128 | 443 | 14 | 2 × 13, 14 × 14 |

With `gain = 0.5` (`D = 8`, `gamma = 2.2`):

| `v` | `X_c[v]` | `none` | `ordered` |
|-----|----------|--------|-----------|
| 128 | 896 | 28 | 16 × 28 |
| 255 | 4080 | 128 | 8 × 127, 8 × 128 |

Table entries fit in 16 bits. They are computed in floating point, so a platform with single precision may differ by one step where the exact value lies next to a rounding boundary; the test vectors avoid such cases.

### Colour Correction

- **Per colour:** `gamma` and `gain` each take one value for all colours or an (R, G, B) triple. `gain` (0–1) scales the linear output and sets the white point. A gain below 1 reduces the number of distinct levels of that colour.
- **Per panel:** `panel_correction` is an optional list of exactly `chain` entries, one per chain position. Position 0 is the panel wired to the controller. Each entry is empty (use the connection-wide values) or gives `gamma`, `gain` or both, each as a value or triple. A given field **replaces** the connection-wide one; gains are not multiplied.
- **Column to panel:** with `m` from [Scan Geometry](#scan-geometry), frame column `x` is on position `chain − 1 − (x div (width × m))`, because the first column shifted travels to the far end of the chain.

Each distinct correction needs three tables (1 536 bytes). Without `panel_correction` there is only one set. Correction values are fixed at `start`. Finding suitable values (by eye or with a meter) is up to the user.

Correction happens only during conversion, so it does not affect refresh timing, plane buffers or the dithering thresholds. `driver_init` current-gain registers are independent of it.

### Driver-IC Initialisation

Most generic panels use plain shift registers and need no initialisation. Some column drivers (FM6126A, FM6127, ICN2038S) power up with their internal registers cleared (very dim or blank output, ghosting) and need configuration words once at start-up. The connection provides the mechanism; the register words and latch counts are **not fixed in this spec**. Each panel chip spec (category `led`) lists them from its datasheet and passes them as `driver_init: [(register_word, latch_clocks), ...]`.

Sequence per entry, with OE HIGH throughout:

1. `register_word` is 16 bits, one per driver output.
2. Clock out `L` columns, the **whole chain**. In column `i` (0 = first shifted), drive all six data lines with bit `15 − (i mod 16)` of the word.
3. Hold LAT HIGH during the last `latch_clocks` CLK cycles, then LOW.

`L` must be a multiple of 16 when `driver_init` is given. After the last entry the normal refresh starts.

## Interface Contract

`HUB75Connection` derives from the language's `Connection` base, so it has the enable pin and the software enable gate. It is write-only and has no INT pin. A frame is replaced atomically.

It is set up in two steps:

1. The **user constructs** the connection with the wiring and controller facts ([Connection Parameters](#connection-parameters)). No peripheral is started and the panel stays dark.
2. The **panel driver calls `start`** with a panel configuration ([Panel Configuration](#panel-configuration)). The connection holds no knowledge of any panel model.

| Operation | Parameters | Returns | Notes |
|-----------|------------|---------|-------|
| constructor | connection parameters | — | Store the wiring; drive OE HIGH |
| `start` | panel configuration | — | Validate, claim pins and peripherals, allocate the plane buffers, build the conversion tables, run `driver_init` if given, start the refresh engine (black until the first frame). Allowed once; a failed `start` releases what it claimed |
| `write_frame` | `data: bytes` | — | `data` is in [Frame Layout](#frame-layout), row-major, 3 bytes per pixel in R, G, B order, `width × chain × height × 3` bytes. If an earlier swap is still pending, block until it is done. Then convert into the **back** buffer and request a swap at the next frame boundary (no tearing), and return without waiting for that swap |
| `write` | `data: bytes` | — | Same as `write_frame` |
| `read`, `write_read` | — | — | Not supported; report an error |
| `set_brightness` | `level: int` (0–255) | — | Takes effect at the next frame boundary without the caller resending the frame. Separate-OE engines only change OE timing; stream engines rewrite the OE bits of the buffers |
| `clear` | — | — | Same as `write_frame` of an all-zero frame, without a caller-allocated buffer |
| `wait_frame` | — | — | Block until the most recently submitted frame is on the panel |
| `enable` / `disable` | — | — | `disable` stops lighting the panel (OE HIGH), drives the EN pin inactive and turns later writes into no-ops. `enable` resumes with the last frame accepted |
| `close` | — | — | Stop the engine, drive OE HIGH and all other lines LOW, release pins, peripherals and memory |

`write_frame` does not retain the caller's buffer, so the caller may reuse it as soon as the call returns.

In C++, `Connection::enable()` and `disable()` are not virtual today. The implementation makes them virtual so this connection can blank the panel.

## Connection Parameters

Given by the user to the constructor.

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `pins` | struct | — | `r1 g1 b1 r2 g2 b2 a [b] [c] [d] [e] clk lat oe` |
| `clock_hz` | int | 10 000 000 | Shift clock the wiring supports, up to 25 MHz. Lower it for long cables or chains |
| `en_pin`, `en_active_high` | OutputPin, bool | none, true | Optional enable of the level shifter or panel supply |

## Panel Configuration

Passed to `start` by the panel driver. The defaults apply when a field is omitted.

| Field | Type | Default | Description |
|-------|------|---------|-------------|
| `width` | int | 64 | Pixels per panel, horizontal |
| `height` | int | 32 | Pixels per panel, vertical: 16, 32 or 64 |
| `chain` | int | 1 | Number of panels in the electrical daisy chain. Their physical arrangement is not known to the connection |
| `scan` | int | `height / 2` | Number of row addresses, see [Scan Geometry](#scan-geometry) |
| `driver_init` | list | none | See [Driver-IC Initialisation](#driver-ic-initialisation) |
| `invert_clk` | bool | false | Invert CLK for panels that sample on the other edge |
| `blanking_ns` | int | 400 | Minimum OE HIGH time between slots. Raise it if ghosting is visible |
| `max_clock_hz` | int | 25 000 000 | Fastest shift clock the panel accepts |
| `bit_depth` | int | 8 | BCM planes per channel, 1–10 |
| `gamma` | float or (R, G, B) | 2.2 | Gamma per colour, > 0 (1.0 = linear), see [Colour Correction](#colour-correction) |
| `gain` | float or (R, G, B) | 1.0 | Linear scale per colour, 0–1 |
| `panel_correction` | list | none | Per chain position overrides of `gamma` / `gain` |
| `dither` | enum | `none` | `none` or `ordered`, see [Colour Conversion and Dithering](#colour-conversion-and-dithering) |
| `brightness` | int | 255 | Initial global brightness, 0–255 |
| `min_refresh_hz` | int | 100 | Required refresh rate, ≥ 1; determines `base` |

## Error Handling

| Condition | When |
|-----------|------|
| Invalid geometry or setting | `start`: a parameter outside the range above, an unsupported `scan`, a `panel_correction` whose length is not `chain`, or `L` not a multiple of 16 with `driver_init` |
| Invalid pins | `start`: a platform layout constraint is violated, an address line is missing, or a pin or peripheral is already claimed |
| Refresh too slow | `start`: `min_refresh_hz` cannot be met even with `base = 1` |
| Out of memory | `start`: plane buffers or conversion tables cannot be allocated |
| Bad frame size | `write_frame`: wrong length; the displayed frame stays unchanged |
| Unsupported operation | `read`, `write_read` |
| Wrong state | a second `start`; `write_frame`, `set_brightness`, `clear` or `wait_frame` before `start`; any operation after `close` |

How errors are reported:

- **Python:** `ValueError` for configuration, pin and frame-size errors, `MemoryError` for allocation, `OSError` for wrong state and unsupported operations.
- **C++** (no exceptions): a failed `start` returns false and makes `valid()` return false, as in `DisplayConnection`, and later calls do nothing. Run-time failures make `ok()` return false.
- **Rust:** every fallible operation returns `Result` with an error enum covering the table.

**Memory budget** for the double-buffered planes: `2 × S × bit_depth × L × word_bytes`, plus DMA descriptors and 1 536 bytes of conversion tables per distinct correction. `word_bytes` is 1 on RP2040 / RP2350 and 2 on ESP32 / ESP32-S3. `S × L` equals `width × chain × height / 2`.

| Frame, `bit_depth = 8` | `word_bytes = 1` | `word_bytes = 2` |
|------------------------|------------------|------------------|
| 64×32 | 16 384 | 32 768 |
| 256×64 | 131 072 | 262 144 |

Stream engines or CircuitPython wrappers that need the last frame to reapply brightness may also keep a copy of it.

## Platform Support

| Platform | Support | Mechanism |
|----------|---------|-----------|
| C++ Pico SDK | **Yes** | Two PIO state machines + chained DMA channels |
| C++ ESP-IDF | **Yes** | ESP32-S3: LCD_CAM, 16-bit + circular DMA. ESP32: I²S parallel mode, 16-bit + circular DMA |
| C++ Arduino | **Yes (ESP32 and ESP32-S3 only)** | Same peripheral code as ESP-IDF (Arduino-ESP32 is built on IDF). Other chips and Arduino cores: not supported |
| Rust ESP32-S3 | **Yes** | `esp-hal` LCD_CAM parallel output + DMA. Chip-specific; not generic over `embedded-hal` (no parallel-bus trait exists) |
| MicroPython | **Yes (RP2 port only)** | `rp2.StateMachine` PIO program + `rp2.DMA`. Raises on other ports |
| CircuitPython | **Yes** | Wraps the core `rgbmatrix` + `framebufferio` modules (RP2040, ESP32-S2/S3, SAMD51, nRF52840, STM32F4); `write_frame` blits into the framebuffer |
| Go TinyGo | Deferred | RP2040 PIO via `piolib`; follow-up once the Pico SDK and MicroPython engines have fixed the PIO program |
| C++ Zephyr | Deferred | RP2350 (`rpi_pico2`) via the PIO driver + DMA; follow-up |
| C++ STM32Cube | Deferred | F411: timer-triggered DMA to `GPIOx->BSRR`/`ODR`; small panels only |
| C++ Linux GCC | Deferred / bridge | Needs memory-mapped GPIO registers, an isolated CPU core and root, as `rpi-rgb-led-matrix`; the GPIO character-device ioctl path is ~100× too slow. Not part of this transport — see [Out of Scope](#out-of-scope) |
| Python Linux, Node.js/Node-RED, JVM, Go Linux, Rust Linux | **No** | No deterministic µs-timing and no DMA path to GPIO from userspace; repository rule forbids cgo / native helper libraries |

### Per-platform notes

The hardware routes below have not been prototyped. Confirm them on hardware and correct this spec if they do not hold.

**Pico SDK.** Two PIO state machines, each fed by chained DMA so the CPU does no work in steady state. The data machine uses `R1…B2` as its `out` pins and `CLK`, `LAT` as side-set. The row machine outputs the address lines and OE and takes an on-time per slot. They synchronise through PIO IRQs so that LAT, address and OE follow [Row Cycle](#row-cycle). Two PIO cycles per pixel give a clock divider of `sys_clk / (2 × clock_hz)`. RP2040 and RP2350 are both supported. The handshake adds a few clock periods to each slot whose length is set by the shift, so the real refresh rate is slightly below the formula; the difference is well under 1 % for a 64×32 panel but larger for very short rows.

**ESP-IDF, ESP32-S3.** LCD_CAM in 16-bit parallel mode; PCLK is CLK. Each word carries every other signal:

| Bit | 0–5 | 6 | 7 | 8–12 | 13–15 |
|-----|-----|---|---|------|-------|
| Signal | R1 G1 B1 R2 G2 B2 | LAT | OE | A B C D E | unused (0) |

A circular GDMA descriptor chain streams the frame with no CPU work; repeated transmissions of a high plane are repeated descriptors, not copies. A buffer swap relinks the chain at the frame boundary. The `esp_lcd` i80 API is transaction based, so expect to use the lower-level LCD_CAM and GDMA interfaces. Buffers live in internal DMA-capable SRAM; PSRAM is possible for large chains at a lower `clock_hz`.

**ESP-IDF, ESP32.** I²S parallel (LCD) mode, 16-bit, same word layout and descriptor scheme. The word order written to memory must compensate for the I²S FIFO's ordering of 16-bit samples. It has its own tests; passing on ESP32-S3 says nothing about it. The shift clock is at most 20 MHz and `L` must be even.

**ESP32 and ESP32-S3.** Only one connection can run at a time. The shift clock is an integer division (`160 MHz / n` on ESP32-S3, `40 MHz / n` on ESP32) and never exceeds `clock_hz`. A swap is detected through the DMA end-of-frame marker of the first or last descriptor of a chain. CLK is routed inverted for panels that sample on the rising edge, as `ESP32-HUB75-MatrixPanel-DMA` does by default; confirm the edge with a logic analyser.

**Rust ESP32-S3.** Same hardware route and word layout via the `esp-hal` `I8080` driver and a custom circular DMA buffer, behind the `esp32s3` feature of the `periph` crate. The hardware engine is not generic over `embedded-hal`. Nothing is allocated: the caller provides tables, plane buffers and DMA descriptors, `panel_correction` is limited to chains of 32, and a swap is detected when the DMA hands back the first descriptor of the new ring. `disable` blanks by setting all on-times to zero. Linux targets do not get the hardware engine.

**MicroPython (RP2).** The same two PIO programs in `@rp2.asm_pio`, DMA through `rp2.DMA` with chaining, and conversion in a `@micropython.viper` function. Raises `NotImplementedError` on other ports. The constructor takes an extra `sm_id` (default 0, first of two state machines in one PIO block), because MicroPython cannot tell whether another program uses them. `disable` blanks by swapping in zero on-times.

**CircuitPython.** Wraps `rgbmatrix.RGBMatrix`:

- Pass `width = L`, `log2(S)` address pins, `tile = 1` and `serpentine = False` (set both explicitly), so the module's framebuffer matches [Frame Layout](#frame-layout).
- The framebuffer is RGB565. The wrapper applies colour correction (including `panel_correction`), brightness and dithering itself, quantising red and blue to `min(bit_depth, 5)` bits and green to `min(bit_depth, 6)` bits, placed in the most significant bits of each field. Output is therefore not bit-identical to the other platforms.
- `bit_depth` is also passed to `RGBMatrix` and is limited to what the core module accepts.
- `RGBMatrix` is created in `start`.
- `write_frame` writes the framebuffer and calls `refresh()`; `wait_frame` returns immediately afterwards.
- `clock_hz`, `max_clock_hz`, `blanking_ns`, `invert_clk` and `min_refresh_hz` cannot be honoured; they are accepted, ignored and documented as such.
- The module has no init hook, so `driver_init` is bit-banged with `digitalio` before `RGBMatrix` is created.
- The module's behaviour must be checked against the CircuitPython version targeted.

### Out of Scope

- **Linux hosts driving HUB75 directly.** If a Linux-hosted target (Python, Node-RED, JVM, Go) needs panel output, the right design is a separate **matrix-bridge** transport: a Pico / ESP32 running the engine above as firmware, fed frames over UART or SPI (using the existing `UARTConnection` / `SPIConnection`). That is a follow-up transport, not part of HUB75.
- Temporal dithering (alternating levels across refreshes), which needs several plane sets or continuous re-conversion.
- Parallel chains (a second set of RGB lines).
- The physical arrangement of chained panels (grids, serpentine, rotation): the panel driver's job.
- Extra features of adapter boards (buttons, SD slots).
- HUB08, HUB12 and non-HUB75 LED-bar controllers.

## Sigrok Decoder

Decoder id `hub75` decodes raw logic lines (no stacking). Required channels: `clk`, `lat`, `oe`. Optional: `r1 g1 b1 r2 g2 b2` and `a b c d e`; a full capture needs 14 channels, and an 8-channel analyser can still check timing and addressing without the data lines. Sample at 4 × `clock_hz` or faster; for captures it is practical to lower `clock_hz` (and `min_refresh_hz`).

It annotates shifted columns, LAT pulses, row addresses (`row N`) and OE LOW windows with their duration. For pixel reconstruction it adds up, per frame and for each latched bit, the on-time during which that bit was set, divides by the total on-time of the row and reports a linear level. This works for both engine types, including repeated transmissions, and does not depend on `brightness`. It emits a `frame` record per full scan of all row addresses. Conformance checks use it to verify geometry, address sequence, plane weights, blanking and refresh rate.

## Implementation Checklist

Tick each box as the item is committed. The PR may not be opened until every box is ticked.

### C++
- [x] `cpp/src/connection/Connection.h` — make `enable()` / `disable()` virtual
- [x] `cpp/src/connection/HUB75Connection.h` — `HUB75Connection` interface and `HUB75PanelConfig`; Doxygen `/** @brief */` on every public item
- [x] `cpp/src/connection/HUB75Connection.cpp` — conversion, dithering and timing shared by all platforms
- [x] `cpp/src/connection/HUB75ConnectionMock.h` — records submitted frames, for chip-driver unit tests
- [x] `cpp/src/connection/HUB75ConnectionPicoSDK.h` — Doxygen (header-only, PIO + DMA)
- [x] `cpp/src/connection/HUB75ConnectionESPIDF.h` — Doxygen (header-only, LCD_CAM / I²S)
- [x] Arduino (ESP32, ESP32-S3) include shim for the ESP-IDF implementation
- [x] Host unit tests: conversion test vectors (including gain and the column-to-panel mapping) and `base` / refresh reference values
- [x] Tests (Pico SDK)
- [x] Tests (ESP-IDF, ESP32-S3)
- [x] Tests (ESP-IDF, ESP32)
- [x] Tests (Arduino ESP32)

### Python
- [x] `python/periph/connection/hub75_micropython.py` — Google-style docstring on class and every public method (RP2 only)
- [x] `python/periph/connection/hub75_circuitpython.py` — Google-style docstring on class and every public method
- [x] `python/periph/connection/hub75_mock.py`
- [x] Unit tests: conversion test vectors (including gain and the column-to-panel mapping) and `base` / refresh reference values
- [x] Tests (MicroPython)
- [x] Tests (CircuitPython)

### Rust
- [x] `rust/periph/src/connection/hub75.rs` — `//!` module doc + `///` on every `pub` item (ESP32-S3 engine; mock, conversion and timing available on all targets)
- [x] Unit tests: conversion test vectors (including gain and the column-to-panel mapping) and `base` / refresh reference values
- [x] Tests (ESP32-S3)

### Sigrok
- [x] Decoder `sigrok/hub75/__init__.py` — module docstring describing signal channels and annotations
- [x] Decoder `sigrok/hub75/pd.py` — annotates columns, row / OE windows and frames; produces `OUTPUT_ANN` and `OUTPUT_PYTHON` (see `specs/sigrok_annotations.md`)
- [x] Sample capture in `sigrok/tests/hub75/` (`HUB75-Test.sr` synthetic, from `generate_capture.py`; `HUB75-Pico2-64x64.sr` recorded from the Pico SDK engine on a Pico 2, checked with `compare_capture.py`)

## Follow-up Work

Not part of the first implementation PR:

- Go TinyGo (RP2040 PIO)
- C++ Zephyr (RP2350 PIO)
- C++ STM32Cube (F411 timer-DMA)
- Matrix-bridge transport for Linux hosts (separate transport spec)
- Temporal dithering
