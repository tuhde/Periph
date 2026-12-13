# Shared Spec: MIPI DCS colour TFT base

**Used by:** `specs/display/st7789.md`; `specs/display/st7735.md`; `specs/display/ili9341.md`; `specs/display/gc9a01.md`; `specs/display/st7796s.md`; intended for ILI9488 (#910)
**Transport:** `DisplayConnection` with pixel-stream mode (`specs/transport_display.md`)
**Category:** `display`

## Overview

The colour TFT controllers listed above share one command family (MIPI DCS): a column / row address window, one memory-write command followed by a pixel stream, `MADCTL` for orientation and colour order, and common sleep, inversion, scroll and partial commands. This document defines the **shared base** that implements it once per language. A chip spec only states what differs: controller RAM size, defaults, pixel format, extra initialisation, timings and vendor commands.

This is not a chip spec: there is no `chips/` driver for it on its own, no examples, no README row, no sigrok decoder and no UIFlow / Node-RED entry. It is implemented together with the first chip that needs it (ST7789).

The base has **no framebuffer**. All drawing goes straight to display RAM through a window (`specs/transport_display.md`, "Consequences for colour TFT chip drivers"); there is no `show()`.

## Commands

A command byte is sent with D/C# low, its parameters with D/C# high (`send_command(cmd, params)`). 16-bit parameters are big-endian.

| Code | Name | Parameters | Description |
|------|------|------------|-------------|
| `0x01` | SWRESET | — | Software reset |
| `0x10` / `0x11` | SLPIN / SLPOUT | — | Sleep in / out |
| `0x12` / `0x13` | PTLON / NORON | — | Partial mode on / normal mode (also ends scroll mode) |
| `0x20` / `0x21` | INVOFF / INVON | — | Display inversion off / on |
| `0x26` | GAMSET | 1 | Gamma curve: `0x01`, `0x02`, `0x04`, `0x08` (curve 1–4) |
| `0x28` / `0x29` | DISPOFF / DISPON | — | Display off / on (RAM kept) |
| `0x2A` | CASET | XS (2), XE (2) | Column window, inclusive |
| `0x2B` | RASET | YS (2), YE (2) | Row window, inclusive |
| `0x2C` | RAMWR | pixels… | Memory write from the window start; any other command ends it |
| `0x30` | PTLAR | start row (2), end row (2) | Partial area |
| `0x33` | VSCRDEF | TFA (2), VSA (2), BFA (2) | Scroll areas in RAM lines; TFA + VSA + BFA = RAM height |
| `0x34` / `0x35` | TEOFF / TEON | — / 1 | Tearing-effect output; parameter `0x00` = V-blank, `0x01` = V- and H-blank |
| `0x36` | MADCTL | 1 | `0x80` MY, `0x40` MX, `0x20` MV, `0x10` ML, `0x08` BGR, `0x04` MH |
| `0x37` | VSCSAD | line (2) | RAM line shown first in the scroll area |
| `0x38` / `0x39` | IDMOFF / IDMON | — | Idle mode (8 colours) off / on |
| `0x3A` | COLMOD | 1 | Interface pixel format: `0x55` = 16 bit (RGB565), `0x66` = 18 bit |
| `0xDA` / `0xDB` / `0xDC` | RDID1 / 2 / 3 | read 1 | Identification bytes |

## Geometry, rotation and panel offsets

A panel is often smaller than the controller RAM, so its visible pixels start at an offset. Four values describe it, all given for **rotation 0** (`MADCTL` MY = MX = MV = 0): visible `width`, `height`, and `x_offset`, `y_offset` (RAM column and row of the top-left visible pixel). The chip spec supplies the RAM size `RAM_WIDTH` × `RAM_HEIGHT` and the default offsets; a chip whose RAM size depends on the module (ST7735, set by its GM pins) sets it per instance. `width + x_offset ≤ RAM_WIDTH` and `height + y_offset ≤ RAM_HEIGHT`, else a value error.

`rotation` is 0–3 (clockwise quarter turns). With `W`, `H`, `x0`, `y0` the rotation-0 values and `RW`, `RH` the RAM size:

| rotation | MADCTL (before BGR) | logical size | column offset | row offset |
|----------|---------------------|--------------|---------------|------------|
| 0 | `0x00` | W × H | `x0` | `y0` |
| 1 | `0x60` (MX \| MV) | H × W | `y0` | `RW − W − x0` |
| 2 | `0xC0` (MY \| MX) | W × H | `RW − W − x0` | `RH − H − y0` |
| 3 | `0xA0` (MY \| MV) | H × W | `RH − H − y0` | `x0` |

`MADCTL = (rotation bits ^ (0x40 if mirror_x)) | (0x08 if bgr)`. `mirror_x` (default False) is for modules that mount the panel mirrored: the base flips `MX` in every rotation and leaves the offset table as it is, so it is only defined for panels centred on the RAM width (`2 * x0 + W = RW`, else a value error). Changing rotation does not redraw: the application must draw again.

A window at logical `(x, y, w, h)` is sent as `CASET(x + col, x + col + w − 1)`, `RASET(y + row, y + row + h − 1)`, then `RAMWR`.

## Pixel data

The base takes and returns colours as **RGB565** integers: `color565(r, g, b) = ((r & 0xF8) << 8) | ((g & 0xFC) << 3) | (b >> 3)`.

The chip spec names the wire format (`PixelFormat.RGB565` or `RGB666`) and the matching `COLMOD`. The base always uses `send_fill(color, count, format)` and `send_pixels(data, format)`, so an 18-bit chip needs no other change.

Bitmaps are RGB565, row by row, either **big-endian bytes** or **16-bit host values** (Python: `little_endian=True`; other languages: the 16-bit overload), as in `specs/transport_display.md` "Pixel formats".

Pixel data is written between `begin_write(RAMWR)` and `end_write()`. `end_write` must run on every path, including errors. Each TFT chip spec confirms that CS# may rise between pieces of one memory write.

## Initialization skeleton

1. `set_backlight(false)`.
2. `reset()` (no-op without a RES pin), wait `RESET_WAIT_MS`.
3. `SWRESET`, wait `SWRESET_WAIT_MS`.
4. `SLPOUT`, wait `SLPOUT_WAIT_MS`.
5. `COLMOD`, `MADCTL`.
6. `INVON` or `INVOFF`.
7. **Chip hook** (`init_extra`): vendor commands; empty in the base.
8. `NORON`.
9. Fill the visible panel black.
10. `DISPON`.
11. `set_backlight(true)`.

The three waits are chip constants.

## Interface Contract

### `MipiTftMinimal` (abstract)

| Operation | Parameters | Returns | Notes |
|-----------|------------|---------|-------|
| `init` | `connection` (`DisplayConnection`, `busy=None`), `width`, `height`, `x_offset=None`, `y_offset=None`, `rotation=0`, `invert`, `bgr`, `mirror_x=False` | — | Defaults come from the chip; runs the initialization skeleton |
| `width` / `height` | — | `int` | Logical size at the current rotation |
| `fill` | `color` | — | Whole screen |
| `fill_rect` | `x, y, w, h, color` | — | Clipped to the screen; empty result sends nothing |
| `draw_pixel` | `x, y, color` | — | Outside the screen: ignored |
| `blit` | `x, y, w, h, data` | — | RGB565 bitmap of `w × h` pixels, clipped to the screen (only the visible part of each row is sent, inside one memory write). Data shorter than `w × h` pixels is a value error |
| `display_on` / `display_off` | — | — | `DISPON` / `DISPOFF` |
| `set_backlight` | `on` | — | Forwards to the connection |
| `color565` | `r, g, b` (0–255) | `int` | Static |

**Constants:** `BLACK = 0x0000`, `WHITE = 0xFFFF`, `RED = 0xF800`, `GREEN = 0x07E0`, `BLUE = 0x001F`, `YELLOW = 0xFFE0`, `CYAN = 0x07FF`, `MAGENTA = 0xF81F`.

### Full operations (`MipiTftFullOps`)

A chip's `Full` class extends its own `Minimal` class (which extends `MipiTftMinimal`) and gains the generic operations from one shared mix-in, so they are written once: Python mix-in class, C++ template `MipiTftFullOps<Base> : public Base`, Node.js mix-in function, Rust trait with default methods, Java interface with default methods (also used by Kotlin and Groovy drivers, or their native equivalent), Go embedded struct.

| Operation | Parameters | Returns | Notes |
|-----------|------------|---------|-------|
| `set_rotation` | `rotation` (0–3) | — | `MADCTL`, updates size and offsets |
| `set_color_order` | `bgr: bool` | — | `MADCTL` bit `0x08` |
| `set_inversion` | `on: bool` | — | `INVON` / `INVOFF`, the raw controller state |
| `draw_hline` / `draw_vline` | `x, y, length, color` | — | Via `fill_rect` |
| `draw_line` | `x0, y0, x1, y1, color` | — | Bresenham; horizontal / vertical runs are sent as one window |
| `draw_rect` | `x, y, w, h, color, fill=False` | — | Outline or filled |
| `begin_pixels` | `x, y, w, h` | — | Set the window and open the memory write; the window must lie inside the screen (value error) |
| `write_pixels` | `data` | — | Append pixels (both source representations) |
| `end_pixels` | — | — | Close the memory write; no other driver call is allowed between `begin_pixels` and `end_pixels` |
| `set_scroll_area` | `top: int = 0, bottom: int = 0` | — | Fixed rows at the top and bottom of the panel. `VSCRDEF(TFA = y0 + top, VSA = H − top − bottom, BFA = RH − TFA − VSA)` |
| `scroll` | `offset: int` | — | `VSCSAD(y0 + top + (offset mod VSA))` |
| `scroll_off` | — | — | `NORON`, then `VSCSAD(0)` |
| `set_partial_area` | `first_row, last_row` | — | Panel rows; `PTLAR(y0 + first_row, y0 + last_row)`, `PTLON` |
| `partial_off` | — | — | `NORON` |
| `set_idle` | `on: bool` | — | `IDMON` / `IDMOFF` |
| `set_tearing` | `on: bool, hblank: bool = False` | — | `TEON` / `TEOFF` |
| `set_gamma_curve` | `curve: int` (1–4) | — | `GAMSET(1 << (curve − 1))` |
| `sleep` | — | — | Backlight off, `DISPOFF`, `SLPIN`, wait `SLPIN_WAIT_MS` |
| `wake` | — | — | `SLPOUT`, wait `SLPOUT_WAIT_MS`, `DISPON`, backlight on |
| `read_id` | — | 3 ints | `RDID1`–`RDID3`, one byte each. Needs a half-duplex wire mode; errors in `SIMPLEX` |
| `send_command` | `command, params=b""` | — | Escape hatch |

Scrolling and partial mode work on RAM lines, which run along the panel's long axis as seen in rotation 0; `set_scroll_area`, `scroll` and `set_partial_area` raise a value error at any other rotation.

## Files

| Language | Base files |
|----------|-----------|
| Python | `python/periph/chips/display/mipi_dcs_tft.py` |
| C++ | `cpp/src/chips/display/MipiDcsTft.h` |
| Node.js | `nodejs/packages/periph/src/chips/display/mipi_dcs_tft.js` |
| Rust | `rust/periph/src/chips/display/mipi_dcs_tft.rs` |
| Go | `go/periph/chips/display/mipi_dcs_tft.go` |
| JVM | `MipiTftMinimal`, `MipiTftFullOps` in each of `periph-java`, `periph-kotlin`, `periph-groovy` |

Framework packaging (UIFlow, Node-RED) must bundle the base file with each chip driver that needs it.

## Notes for the sibling chips

- ILI parts are typically wired BGR and several need no inversion: these are chip defaults. Several also need `mirror_x`.
- ILI9488 sets `PixelFormat.RGB666` and `COLMOD 0x66`.
- Chips with other RAM sizes only change `RAM_WIDTH` / `RAM_HEIGHT` (the ST7735 per panel preset); the offset table above still applies.
- libsigrokdecode already ships an `st7735` decoder, so the ST7735 decoder has the id `periph_st7735`.
