# Chip Spec: HUB75 Panel

**Manufacturer:** various (generic HUB75 / HUB75E RGB LED matrix modules)  
**Datasheet:** none; there is no common datasheet. The electrical protocol is defined in `specs/transport_hub75.md`  
**Category:** led  
**Transports:** HUB75 (`specs/transport_hub75.md`)

## Overview

A generic driver for HUB75 RGB LED matrix panels, single or chained. It holds everything about the panels and how they are arranged, keeps a frame buffer, maps logical pixel coordinates to the connection's electrical frame, and offers simple drawing operations. Refresh, binary code modulation, colour conversion and dithering are the connection's job.

A panel model with its own quirks (a driver IC that needs initialisation words, an unusual scan mapping) gets its own spec later, as a subclass that fixes those values. This spec contains no register words for any driver IC.

## Transport Configuration

### HUB75

The user constructs a `HUB75Connection` with pins and clock. The driver's constructor calls `connection.start(...)` once with the panel configuration:

| Panel configuration field | Source in this driver |
|---------------------------|-----------------------|
| `width`, `height` | constructor, one panel |
| `chain` | `panels_x × panels_y` |
| `scan`, `driver_init`, `invert_clk`, `blanking_ns`, `max_clock_hz` | panel facts, constructor (Full) or fixed by a model subclass |
| `gamma`, `gain`, `panel_correction`, `bit_depth`, `dither`, `brightness`, `min_refresh_hz` | user settings, constructor (Full) |

Fields the user does not set are left to the transport's defaults. The driver depends only on the `HUB75Connection` interface, so it works with the mock.

## Initialization Sequence

1. Validate the arrangement and, if `scan ≠ height / 2`, the `pixel_map`
2. Allocate the frame buffer, all black: `width × height × panels_x × panels_y × 3` bytes
3. Call `connection.start(panel_config)`

The panel shows black afterwards. No delay is needed.

## Chained Panels

### Arrangement

Panels form a grid of `panels_x` columns × `panels_y` rows, **as seen from the front**, on one daisy chain. All panels in the grid are the same model. Chain position 0 is the panel wired to the controller; it is also the index used by `panel_correction`.

| Setting | Values | Default | Meaning |
|---------|--------|---------|---------|
| `panels_x`, `panels_y` | ≥ 1 | 1, 1 | Grid size |
| `chain_start` | `top_right`, `top_left`, `bottom_right`, `bottom_left` | `top_right` | Corner holding chain position 0 |
| `chain_order` | `progressive`, `serpentine` | `progressive` | `progressive`: every row of panels is chained in the same direction, with a long cable back between rows. `serpentine`: the direction alternates from row to row |
| `rotation` | 0, 90, 180, 270 | 0 | Rotates the whole picture clockwise, in degrees |

**Mounting rule.** An *upright* panel, seen from the front, has its input on the right, so column 0 is on the left. A row chained from right to left uses upright panels; a row chained from left to right uses panels turned by 180°. Consequently, in a `serpentine` grid every second row of panels hangs upside down. The upright case is confirmed on hardware with a single 64×64 panel; chains and panels turned by 180° are not yet confirmed. The demo's orientation pattern shows whether the rule holds.

Chains that run column by column are covered by mounting the grid as rows and setting `rotation`. Arbitrary per-panel placement, mixed panel sizes and parallel chains are out of scope.

### Canvas

The logical canvas the user draws on is `panels_x × width` by `panels_y × height` pixels, with the two swapped for `rotation` 90 or 270. `(0, 0)` is the top left corner of the picture, `x` grows to the right and `y` downwards.

### Coordinate Mapping

`W = panels_x × width`, `H = panels_y × height`:

```
# 1. undo canvas rotation: (x, y) -> (X, Y) on the physical grid
  0:  X = x,          Y = y
 90:  X = W - 1 - y,  Y = x
180:  X = W - 1 - x,  Y = H - 1 - y
270:  X = y,          Y = H - 1 - x

# 2. find the panel and the position on it
col, u = divmod(X, width)
row, v = divmod(Y, height)

r = row if chain_start is top_* else panels_y - 1 - row
from_right = chain_start is *_right
if chain_order == serpentine and r is odd: from_right = not from_right

k = panels_x - 1 - col if from_right else col
n = r * panels_x + k                      # chain position

# 3. panels in left-to-right rows hang upside down
if not from_right: u, v = width - 1 - u, height - 1 - v

# 4. position on the panel in electrical coordinates
ex, ey = pixel_map(u, v)                  # identity when scan == height / 2

# 5. position in the connection's frame
m = height / (2 × scan)
frame_x = (panels_x × panels_y - 1 - n) × width × m + ex
frame_y = ey
```

The frame buffer is stored directly in the connection's frame layout (`width × m × chain` columns by `2 × scan` rows), so `show()` passes it to `write_frame` without another copy.

A single panel, and any single row chained from the right, map as the identity.

### Mapping test vectors

`width = 64`, `height = 32`, standard scan, settings not listed are at their defaults:

| Settings | `(x, y)` | `n` | `(frame_x, frame_y)` |
|----------|----------|-----|----------------------|
| `panels_x=2` | (0, 0) | 1 | (0, 0) |
| `panels_x=2` | (127, 31) | 0 | (127, 31) |
| `panels_x=2`, `chain_start=top_left` | (0, 0) | 0 | (127, 31) |
| `panels_x=2`, `panels_y=2`, `serpentine` | (0, 0) | 1 | (128, 0) |
| `panels_x=2`, `panels_y=2`, `serpentine` | (127, 0) | 0 | (255, 0) |
| `panels_x=2`, `panels_y=2`, `serpentine` | (0, 32) | 2 | (127, 31) |
| `panels_x=2`, `panels_y=2`, `serpentine` | (127, 63) | 3 | (0, 0) |
| `panels_x=2`, `panels_y=2`, `progressive` | (0, 32) | 3 | (0, 0) |
| `rotation=90` | (0, 0) | 0 | (63, 0) |
| `rotation=90` | (31, 63) | 0 | (0, 31) |

### Non-standard scan

When `scan ≠ height / 2`, the wiring inside the panel differs between models, so the caller (or a model subclass) must supply `pixel_map(u, v) -> (ex, ey)` with `ex` in `0 … width × m − 1` and `ey` in `0 … 2 × scan − 1`. It must be one-to-one; the driver checks this once at construction. No built-in maps are specified here, because none has been verified on hardware.

### Limits of long chains

Every panel added lengthens each row shift. The connection lowers on-time to keep `min_refresh_hz` and fails in `start` if it cannot. Memory grows linearly: the frame buffer takes 3 bytes per pixel, in addition to the connection's plane buffers (transport spec, memory budget). A 256×64 canvas needs 49 152 bytes of frame buffer plus 131 072 or 262 144 bytes of planes.

## Implementation Stages

Colour values are integers, clamped to 0–255.

### Minimal

Goal: light up a single panel with no configuration beyond the connection.

| Operation | Parameters | Returns | Notes |
|-----------|------------|---------|-------|
| `init` | `connection`, `width = 64`, `height = 32` | — | Starts the connection; panel is black |
| `fill` | `r`, `g`, `b` | — | Fill the buffer and show immediately |
| `off` | — | — | Same as `fill(0, 0, 0)` |

**Sensible defaults:** one panel, `scan = height / 2`, no rotation, and the transport defaults for everything else (8 planes, gamma 2.2, no dithering, full brightness, 100 Hz).

### Full

Goal: chained panels, per-pixel drawing, and all panel settings. Extends Minimal. Drawing operations change only the buffer; `show()` makes them visible.

**Constructor:** Minimal's parameters plus `panels_x`, `panels_y`, `chain_start`, `chain_order`, `rotation`, `scan`, `pixel_map`, `driver_init`, `invert_clk`, `blanking_ns`, `max_clock_hz`, `gamma`, `gain`, `panel_correction`, `bit_depth`, `dither`, `brightness`, `min_refresh_hz`. All are optional.

| Operation | Parameters | Returns | Notes |
|-----------|------------|---------|-------|
| *(inherits Minimal)* | | | `fill` and `off` cover the whole canvas |
| `width`, `height` | — | int | Canvas size after rotation |
| `set_pixel` | `x`, `y`, `r`, `g`, `b` | — | Coordinates outside the canvas are ignored |
| `get_pixel` | `x`, `y` | (r, g, b) | From the buffer; (0, 0, 0) outside the canvas |
| `fill_rect` | `x`, `y`, `w`, `h`, `r`, `g`, `b` | — | Clipped to the canvas |
| `blit` | `x`, `y`, `w`, `h`, `data` | — | Copy a row-major RGB888 image; clipped. `data` must be `w × h × 3` bytes |
| `scroll` | `dx`, `dy` | — | Shift the picture, wrapping around |
| `show` | — | — | `connection.write_frame(buffer)` |
| `wait_frame` | — | — | Wait until the shown frame is on the panels |
| `set_brightness` | `level` (0–255) | — | Passed to the connection; acts without `show()` |
| `close` | — | — | `connection.close()` |

Text, fonts, lines and other shapes are out of scope.

**Errors** are reported as the transport spec describes for each language. The driver adds: invalid arrangement settings, a missing or not one-to-one `pixel_map`, and a `blit` buffer of the wrong length.

## Data Conversion

The driver stores and passes 8-bit R, G, B values unchanged. Gamma, gain, brightness and dithering are applied by the connection.

## Platform Scope

Follows the transport:

| Language / platform | Driver |
|---------------------|--------|
| C++ Pico SDK, ESP-IDF, Arduino (ESP32, ESP32-S3) | Yes |
| MicroPython (RP2), CircuitPython | Yes |
| Rust ESP32-S3 | Yes |
| Python Linux, Node.js, Node-RED, JVM, Go Linux, Rust Linux | No (no HUB75 connection) |
| Go TinyGo, C++ Zephyr, C++ STM32Cube, C++ Linux | Deferred with the transport |
| UIFlow 1, UIFlow 2 | **No, an exception to the repository rule.** M5Stack devices run MicroPython on ESP32, and the MicroPython connection supports only RP2. Revisit if an ESP32 MicroPython connection is added |

## Examples

### Demo

For one panel or a chain, with the arrangement set by constants at the top:

1. **Orientation check:** on each panel, show a red marker in its top left corner and `n + 1` white squares, where `n` is its chain position. A wrong arrangement or mounting is visible at once.
2. **Dark gradient:** a horizontal ramp over the lowest quarter of the input range. Run it once with `dither="none"` and once with `dither="ordered"` so the difference can be seen; between the two, close the driver and construct a new connection and driver.
3. **Bouncing square:** a square moving across the whole canvas, crossing panel borders, with `wait_frame()` pacing the animation.

The orientation check needs `n` for a canvas position; the demo computes it from the mapping above.

## Timing Constraints

All timing is produced by the connection. Conformance checks on a capture:

| Check | Bound | `hub75` decoder annotations |
|-------|-------|-----------------------------|
| Blanking between slots | OE HIGH ≥ `blanking_ns` | `blanking_start` / `blanking_end` |
| Refresh period | ≤ `1 / min_refresh_hz` | `refresh_start` / `refresh_end` |

These annotations go in the decoder's `timing` row (`specs/sigrok_annotations.md`).

## Implementation Notes

- The driver takes a `HUB75Connection`, not a register connection; there are no registers.
- Compute the mapping with integer arithmetic. A lookup table is optional and costs memory.
- On CircuitPython the connection's output differs in colour depth (RGB565); the driver does not need to know.

## Sigrok Decoder

No chip-level decoder. The transport decoder `hub75` covers the signals; it reports electrical coordinates, not canvas coordinates.

## Implementation Checklist

Tick each box as the item is committed. The PR may not be opened until every box is ticked. The transport must be implemented first.

### Python
- [x] Driver `python/periph/chips/led/hub75_panel.py` — Google-style docstring on every class and public method
- [x] Examples `python/examples/led/hub75_panel/minimal.py`, `complete.py`, `demo.py` — tiers per `AGENTS.md`
- [x] Tests `python/tests/led/hub75_panel_test.py` (MicroPython)
- [x] Tests `python/tests/led/hub75_panel_test_cp.py` (CircuitPython)
- [x] Unit test `python/tests/led/hub75_panel_test_unit.py` — `hub75_mock`, includes the mapping test vectors and the one-to-one property

### C++
- [x] Driver `cpp/src/chips/led/HUB75Panel.h` / `.cpp` — Doxygen on every class and public method
- [x] Examples `cpp/examples/arduino/led/HUB75Panel/{minimal,complete,demo}/`
- [x] Examples `cpp/examples/espidf/led/HUB75Panel/{minimal,complete,demo}/`
- [x] Examples `cpp/examples/picosdk/led/HUB75Panel/{minimal,complete,demo}/`
- [x] `cpp/src/Periph.h` regenerated
- [x] Tests `cpp/tests/led/hub75_panel_test/` (Arduino), `_test_espidf/`, `_test_picosdk/`
- [x] Unit test `cpp/tests/led/hub75_panel_test_unit/` — `HUB75ConnectionMock`, includes the mapping test vectors

### Rust
- [x] Driver `rust/periph/src/chips/led/hub75_panel.rs` — module and item documentation, unit tests with the mapping test vectors
- [x] Examples `rust/examples/embedded/esp32s3/led/hub75_panel/{minimal,complete,demo}/`
- [x] Tests `rust/tests/led/hub75_panel_test_esp32s3/`

### Conformance
- [x] Checker `conformance/led/hub75_panel_conformance.py`
- [x] Timing config `specs/led/hub75_panel_timing.conf`

### Documentation
- [x] README "Supported chips" row and wiki page
