# node-red-contrib-periph-display

Node-RED nodes for display driver chips: BU9796, GC9A01, HD44780, IL0373, IL0376F, IL0398, IL3820, IL91874, ILI9341, ILI9488, PCD8544, PCF2116, PCF2119, PCF8566, PCF8576, PCF8577C, PCF8578, PCF8579, SH1106, SH1107, SSD1305, SSD1306, SSD1309, SSD1312, SSD1315, SSD1327, SSD1331, SSD1351, SSD1675A, SSD1677, SSD1680, SSD1681, ST7032, ST7036, ST7565, ST7735, ST7789, ST7796S, UC1611S, UC1701, UC8159, UC8176, UC8179, UC8276C — part of the [Periph](https://github.com/tuhde/Periph) library.

**Supported chips (44):** BU9796, GC9A01, HD44780, IL0373, IL0376F, IL0398, IL3820, IL91874, ILI9341, ILI9488, PCD8544, PCF2116, PCF2119, PCF8566, PCF8576, PCF8577C, PCF8578, PCF8579, SH1106, SH1107, SSD1305, SSD1306, SSD1309, SSD1312, SSD1315, SSD1327, SSD1331, SSD1351, SSD1675A, SSD1677, SSD1680, SSD1681, ST7032, ST7036, ST7565, ST7735, ST7789, ST7796S, UC1611S, UC1701, UC8159, UC8176, UC8179, UC8276C.

Each chip has a sensor/actuator node plus a shared `-device` config node that holds the bus settings. Importable example flows are in [`examples/`](https://github.com/tuhde/Periph/tree/main/nodejs/packages/node-red-contrib-periph-display/examples).

## Install

Open Node-RED, go to **Manage Palette → Install** and search for `node-red-contrib-periph-display`.

Or from the command line in your Node-RED user directory:

```sh
npm install node-red-contrib-periph-display
```

## Nodes

| Node | Kind | Description |
|------|------|-------------|
| `bu9796-device` | config | I²C bus and address for a BU9796 |
| `bu9796` | output | Drives a segment LCD through a ROHM BU9796 (BU97960MUV) low duty segment driver: up to 15 segment columns × 8 commons (120 segments) in 1/8 duty. On deploy the start sequence runs (software reset, 80 Hz, all RAM cleared, display on), then the configured duty and contrast are applied. |
| `gc9a01-device` | config | SPI bus and device index for a GC9A01 |
| `gc9a01` | input | Draws on a GC9A01 colour TFT (round, 240 x 240) over SPI. Drawing goes straight to the display RAM; there is no framebuffer and no show . |
| `hd44780-device` | config | I²C bus and address for a HD44780 |
| `hd44780` | input | Writes text on an HD44780 character LCD (16x2, 20x4, ...; also SPLC780D, AiP31068, RW1063) through a PCF8574 I²C backpack, the controller's own I²C interface or a 4-bit parallel GPIO bus. |
| `il0373-device` | config | SPI bus and device index for an IL0373 |
| `il0373` | input | Draws on an IL0373 black/white e-paper panel (104 x 212, e.g. Waveshare 2.13inch e-Paper (D)) over SPI. Drawing messages change the framebuffer only; show sends it and refreshes the panel, which blocks the node until the controller is ready again. |
| `il0376f-device` | config | SPI bus and device index for an IL0376F |
| `il0376f` | input | Draws on an IL0376F black/white/gray e-paper panel (up to 200 x 300, with red in KWR mode) over SPI. The chip has no OTP waveform: configure the module vendor's eight 15-byte LUTs (240 hex characters) or send payload.waveform ; an empty setting is an all-zero placeholder that drives nothing. Drawing messages change the framebuffer only; show sends it and refreshes the panel, which blocks the node until BUSY_N is high. |
| `il0398-device` | config | SPI bus and device index for an IL0398 |
| `il0398` | input | Draws on an IL0398 black/white e-paper panel (up to 400 x 300, black/white/red in KWR mode) over SPI. Drawing messages change the framebuffer only; show sends it and refreshes the panel, which blocks the node for tens of seconds. |
| `il3820-device` | config | SPI bus and device index for an IL3820 |
| `il3820` | input | Draws on an IL3820 black/white e-paper panel (up to 240 x 320) over SPI. Drawing messages change the framebuffer only; show sends it and refreshes the panel, which takes several seconds. Messages for the same panel are processed in order. |
| `il91874-device` | config | SPI bus and device index for an IL91874 |
| `il91874` | input | Draws on an IL91874 black/white e-paper panel (up to 320 x 300, black/white/red in KWR mode) over SPI. Drawing messages change the framebuffer only; show sends it and refreshes the panel, which blocks the node for tens of seconds. |
| `ili9341-device` | config | SPI bus and device index for an ILI9341 |
| `ili9341` | input | Draws on an ILI9341 colour TFT (240 x 320) over SPI. Drawing goes straight to the display RAM; there is no framebuffer and no show . |
| `ili9488-device` | config | SPI bus and device index for an ILI9488 |
| `ili9488` | input | Draws on an ILI9488 colour TFT (320 x 480) over SPI. Drawing goes straight to the display RAM; there is no framebuffer and no show . |
| `pcd8544-device` | config | SPI bus and device index for a PCD8544 |
| `pcd8544` | output | Draws on an 84 x 48 monochrome LCD with a PCD8544 controller (Nokia 3310 / 5110 modules) over SPI. The node needs the SPI bus / chip-select device and the GPIO lines for D/C and RES. Logic is 2.7 to 3.3 V. |
| `pcf2116-device` | config | I²C bus and address for a PCF2116 |
| `pcf2116` | output | Writes text on a PCF2116 / PCF2114 character LCD controller/driver (1 x 24, 2 x 12, 2 x 24 or 4 x 12 characters) over I²C. The driver is write-only: it waits the instruction times instead of reading the busy flag. |
| `pcf2119-device` | config | I²C bus and address for a PCF2119 |
| `pcf2119` | output | Writes text on a PCF2119 / PCF2113 character LCD controller/driver with icons (2 x 16 or 2 x 12 characters) over I²C. The driver is write-only: it waits the instruction times instead of reading the busy flag. |
| `pcf8566-device` | config | I²C bus and address for a PCF8566 |
| `pcf8566` | output | Shows digits on a 7-segment LCD driven by a PCF8566 24-segment LCD driver over I²C (1:4 multiplex, 1/3 bias, up to 12 digits). The chip is write-only, so the node has no output. |
| `pcf8576-device` | config | I²C bus and address for a PCF8576 |
| `pcf8576` | input | Writes 7-segment digits or raw data to a PCF8576 40x4 universal LCD segment driver over I²C. The chip is write-only; any incoming message triggers a single write to display RAM. |
| `pcf8577c-device` | config | Bus configuration for a PCF8577C |
| `pcf8577c` | output | Drives an LCD with a PCF8577C 32/64-segment LCD driver over I²C (fixed address 0x3A): up to 32 segments in direct drive (one backplane) or 64 segments in duplex drive (two backplanes). The chip is write-only, so the node has no output. |
| `pcf8578-device` | config | I²C bus and address for a PCF8578 |
| `pcf8578` | input | Draws on a PCF8578 row/column LCD dot-matrix driver over I²C (stand-alone mixed mode). Any incoming message triggers the writes described below. The device is configured via a pcf8578-device config node. |
| `pcf8579-device` | config | I²C bus and address for a PCF8579 |
| `pcf8579` | input | Draws into the display RAM of a PCF8579 LCD column driver over I²C. The PCF8579 cannot run alone: a PCF8578 (or an equivalent source) must supply the clock, frame sync and row waveforms. Any incoming message triggers the writes described below. The device is configured via a pcf8579-device config node. |
| `sh1106-device` | config | I²C bus and address for a SH1106 |
| `sh1106` | input | Draws on an SH1106 monochrome OLED (132 x 64 RAM, typically a 1.3" 128 x 64 module) over I2C ( 0x3C / 0x3D ) or 4-wire SPI. On SPI the node needs the SPI bus / chip-select device and the GPIO lines for D/C and RES; payload.status is not available. 128-pixel-wide modules show RAM columns 2..129, hence the default column offset of 2 (use 0 for a true 132-column panel). |
| `sh1107-device` | config | I²C bus and address for a SH1107 |
| `sh1107` | input | Draws on an SH1107 monochrome OLED (128 x 128, typically a 1.5" module) over I2C ( 0x3C / 0x3D ) or 4-wire SPI. On SPI the node needs the SPI bus / chip-select device and the GPIO lines for D/C and RES; payload.status is not available. |
| `ssd1305-device` | config | I²C bus and address for a SSD1305 |
| `ssd1305` | input | Draws on an SSD1305 monochrome OLED (132 x 64 RAM, typically a 1.3" 128 x 64 module) over I2C ( 0x3C / 0x3D ) or 4-wire SPI. On SPI the node needs the SPI bus / chip-select device and the GPIO lines for D/C and RES; payload.status is not available. 128-pixel-wide modules usually show RAM columns 4..131, hence the default column offset of 4 (use 0 for a true 132-column panel, 2 for some panels). |
| `ssd1306-device` | config | I²C bus and address for a SSD1306 |
| `ssd1306` | output | Draws on an SSD1306 monochrome OLED (128 x 64 RAM, typically a 0.96" 128 x 64 or 128 x 32 module) over I2C ( 0x3C / 0x3D ) or 4-wire SPI. On SPI the node needs the SPI bus / chip-select device and the GPIO lines for D/C and RES. The chip cannot be read, so there is no status output. External VCC keeps the internal charge pump off for boards that supply the OLED voltage themselves. |
| `ssd1309-device` | config | I²C bus and address for a SSD1309 |
| `ssd1309` | output | Draws on an SSD1309 monochrome OLED (128 x 64 RAM, typically a 0.96" 128 x 64 or 128 x 32 module) over I2C ( 0x3C / 0x3D ) or 4-wire SPI. On SPI the node needs the SPI bus / chip-select device and the GPIO lines for D/C and RES. The chip cannot be read, so there is no status output. The SSD1309 has no charge pump: the board supplies the OLED voltage VCC (7..16 V) itself. |
| `ssd1312-device` | config | I²C bus and address for a SSD1312 |
| `ssd1312` | output | Draws on an SSD1312 monochrome OLED (128 x 64 RAM, typically a 0.96" 128 x 64 or 128 x 32 module) over I2C ( 0x3C / 0x3D ) or 4-wire SPI. On SPI the node needs the SPI bus / chip-select device and the GPIO lines for D/C and RES. The chip cannot be read, so there is no status output. External VCC keeps the internal charge pump off for boards that supply the OLED voltage themselves. |
| `ssd1315-device` | config | I²C bus and address for a SSD1315 |
| `ssd1315` | output | Draws on an SSD1315 monochrome OLED (128 x 64 RAM, typically a 0.96" 128 x 64 or 128 x 32 module) over I2C ( 0x3C / 0x3D ) or 4-wire SPI. On SPI the node needs the SPI bus / chip-select device and the GPIO lines for D/C and RES. The chip cannot be read, so there is no status output. External VCC keeps the internal charge pump off for boards that supply the OLED voltage themselves. |
| `ssd1327-device` | config | I²C bus and address for a SSD1327 |
| `ssd1327` | input | Draws on an SSD1327 16-gray OLED (128 x 128, typically a 1.5" module) over I2C ( 0x3C / 0x3D ) or 4-wire SPI. On SPI the node needs the SPI bus / chip-select device and the GPIO lines for D/C and RES. The chip is write-only. |
| `ssd1331-device` | config | SPI bus and device index for a SSD1331 |
| `ssd1331` | input | Draws on an SSD1331 96 x 64 RGB OLED (e.g. Waveshare 0.95inch RGB OLED) over SPI. The chip has no BUSY line. Drawing messages change the framebuffer only; show sends it to the display. The hw* messages use the controller's own drawing engine on the display RAM. |
| `ssd1351-device` | config | SPI bus and device index for a SSD1351 |
| `ssd1351` | input | Draws on an SSD1351 128 x 128 RGB OLED (e.g. Waveshare 1.5inch RGB OLED; 128 x 96 for the 1.27inch module) over SPI. The chip is write-only and has no BUSY line. Drawing messages change the framebuffer only; show sends it to the display (32 768 bytes, so the transfer takes tens of milliseconds). |
| `ssd1675a-device` | config | SPI bus and device index for a SSD1675A |
| `ssd1675a` | input | Draws on an SSD1675A black/white/red e-paper panel (up to 160 x 296; IL3897 compatible) over SPI. Drawing messages change the framebuffer only; show sends it and refreshes the panel, which takes several seconds. Messages for the same panel are processed in order. |
| `ssd1677-device` | config | SPI bus and device index for a SSD1677 |
| `ssd1677` | input | Draws on an SSD1677 black/white/red e-paper panel (up to 960 x 680, default 800 x 480) over SPI. Drawing messages change the framebuffer only; show sends it and refreshes the panel, which takes several seconds. Messages for the same panel are processed in order. |
| `ssd1680-device` | config | SPI bus and device index for a SSD1680 |
| `ssd1680` | input | Draws on an SSD1680 black/white/red e-paper panel (up to 176 x 296, e.g. Waveshare 2.7inch e-Paper (B) V2: height 264) over SPI. Drawing messages change the framebuffer only; show sends it and refreshes the panel, which takes several seconds. Messages for the same panel are processed in order. |
| `ssd1681-device` | config | SPI bus and device index for a SSD1681 |
| `ssd1681` | input | Draws on an SSD1681 black/white/red e-paper panel (up to 200 x 200, e.g. Waveshare 1.54inch e-Paper (B/C) V2) over SPI. Drawing messages change the framebuffer only; show sends it and refreshes the panel, which takes several seconds. Messages for the same panel are processed in order. |
| `st7032-device` | config | I²C bus and address for a ST7032 |
| `st7032` | input | Writes text on an ST7032 character LCD (for example the Newhaven NHD-C0216CiZ, 2 x 16, 3.3 V) over I²C at address 0x3E. The driver is write-only; there is no BUSY readback. A blank or solid display usually means the contrast needs changing ( payload.contrast ) or the booster capacitors are missing. |
| `st7036-device` | config | SPI bus and device index for a ST7036 |
| `st7036` | output | Writes text on an ST7036 character LCD (EA DOGM081 / DOGM162 / DOGM163) in 4-wire serial mode over SPI. The serial mode is write-only; the chip has no BUSY line. Strapping: PSB = GND, E = 3V3, booster capacitors for 3.3 V. |
| `st7565-device` | config | I²C bus and address for a ST7565 |
| `st7565` | output | Draws on a monochrome LCD with an ST7565 or ST7567 controller (132 x 64 RAM, typically 128 x 64) over 4-wire SPI, or over I2C ( 0x3C .. 0x3F , ST7567A / ST7567S only). On SPI the node needs the SPI bus / chip-select device and the GPIO lines for D/C (A0) and RES. Column offset, regulation ratio and contrast left empty take the chip's default (ST7565: 4, 6.5, 22; ST7567: 0, 5.0, 32). |
| `st7735-device` | config | SPI bus and device index for a ST7735 |
| `st7735` | input | Draws on an ST7735 colour TFT (up to 132 x 162) over SPI. Drawing goes straight to the display RAM; there is no framebuffer and no show . |
| `st7789-device` | config | SPI bus and device index for a ST7789 |
| `st7789` | input | Draws on an ST7789 colour TFT (up to 240 x 320) over SPI. Drawing goes straight to the display RAM; there is no framebuffer and no show . |
| `st7796s-device` | config | SPI bus and device index for a ST7796S |
| `st7796s` | input | Draws on an ST7796S colour TFT (320 x 480) over SPI. Drawing goes straight to the display RAM; there is no framebuffer and no show . |
| `uc1611s-device` | config | I²C bus and address for an UC1611S |
| `uc1611s` | input | Draws on a UC1611s graphic LCD (EA DOGXL240-7, 240 x 128, black/white) over I2C or 4-wire SPI. On I2C the chip has two addresses, command ( 0x38 + 2n ) and data (one higher); the node opens both. On SPI the node needs the SPI bus / chip-select device and the GPIO lines for CD (D/C) and RST; the module must be strapped for 4-wire SPI (BM0 = D13 = VSS), and payload.status is not available. The module runs from 3.3 V only. |
| `uc1701-device` | config | SPI bus and device index for an UC1701 |
| `uc1701` | output | Draws on a monochrome LCD with a UC1701x (e.g. the 102 x 64 EA DOGS102) or NT7534 controller over 4-wire SPI. The node needs the SPI bus / chip-select device and the GPIO lines for D/C (A0, CD) and RES. Changing the chip loads that chip's size, column offset, resistor ratio, contrast and SEG/COM directions. The NT7534 defaults are not verified on a module. On the UC1701 the contrast is limited at resistor ratios 5, 6 and 7 (to 62, 48 and 37) to keep the LCD voltage under 11.5 V. |
| `uc8159-device` | config | SPI bus and device index for an UC8159 |
| `uc8159` | input | Draws on a UC8159 seven-colour e-paper panel (600 x 448, e.g. Waveshare 5.65inch e-Paper (F)) over SPI. Drawing messages change the framebuffer only; show sends it and refreshes the panel, which blocks the node for about 30 seconds. |
| `uc8176-device` | config | SPI bus and device index for an UC8176 |
| `uc8176` | input | Draws on an UC8176 black/white e-paper panel (up to 400 x 300, black/white/red in KWR mode) over SPI. Drawing messages change the framebuffer only; show sends it and refreshes the panel, which blocks the node for tens of seconds. |
| `uc8179-device` | config | SPI bus and device index for an UC8179 |
| `uc8179` | input | Draws on a UC8179 black/white/red e-paper panel (up to 800 x 600) over SPI. Drawing messages change the framebuffer only; show sends it and refreshes the panel, which blocks the node for tens of secondseconds. |
| `uc8276c-device` | config | SPI bus and device index for an UC8276C |
| `uc8276c` | input | Draws on a UC8276C black/white/red e-paper panel (400 x 300, e.g. Waveshare 4.2inch e-Paper (B)) over SPI. Drawing messages change the framebuffer only; show sends it and refreshes the panel, which blocks the node for about 17 seconds. |

## Links

- [GitHub](https://github.com/tuhde/Periph)
- [periph JS driver](https://www.npmjs.com/package/periph)
