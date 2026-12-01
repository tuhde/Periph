# node-red-contrib-periph-rtc

Node-RED nodes for real-time clock chips: BQ32000, DS1307, DS1371, DS3231, MAX31341, MCP7940N, PCF85063A, PCF8523, PCF8563, PCF8573 — part of the [Periph](https://github.com/tuhde/Periph) library.

**Supported chips (10):** BQ32000, DS1307, DS1371, DS3231, MAX31341, MCP7940N, PCF85063A, PCF8523, PCF8563, PCF8573.

Each chip has a sensor/actuator node plus a shared `-device` config node that holds the bus settings. Importable example flows are in [`examples/`](https://github.com/tuhde/Periph/tree/main/nodejs/packages/node-red-contrib-periph-rtc/examples).

## Install

Open Node-RED, go to **Manage Palette → Install** and search for `node-red-contrib-periph-rtc`.

Or from the command line in your Node-RED user directory:

```sh
npm install node-red-contrib-periph-rtc
```

## Nodes

| Node | Kind | Description |
|------|------|-------------|
| `bq32000-device` | config | I²C bus and address for a BQ32000 |
| `bq32000` | input | Reads and sets the calendar clock of a TI BQ32000 real-time clock with backup switchover (coin cell or supercap on VBACK). Address 0x68 . |
| `ds1307-device` | config | I²C bus and address for a DS1307 |
| `ds1307` | input | Reads and sets the calendar clock of a Maxim DS1307 real-time clock with a 3 V backup cell on VBAT. Address 0x68 ; the chip runs from 5 V and supports 100 kHz I²C only. |
| `ds1371-device` | config | I²C bus and address for a DS1371 |
| `ds1371` | input | Reads and sets the 32-bit binary seconds counter of a Maxim DS1371 watchdog clock, as Unix time with its UTC date/time. Address 0x68 . |
| `ds3231-device` | config | Bus configuration for a DS3231 |
| `ds3231` | input | Reads and sets the calendar clock of a DS3231 extremely accurate I²C RTC, and reports its on-chip temperature reading. Fixed address 0x68 . |
| `max31341-device` | config | I²C bus and address for a MAX31341 |
| `max31341` | input | Reads and sets the calendar clock of a Maxim MAX31341 low-current real-time clock. Address 0x69 . On deploy the node checks the chip revision and, if the chip is still in its power-up state, takes it out of reset and starts the oscillator. |
| `mcp7940n-device` | config | I²C bus and address for a MCP7940N |
| `mcp7940n` | input | Reads and sets the calendar clock of a Microchip MCP7940N battery-backed real-time clock. Address 0x6F . The oscillator is off after power-up; setting the clock starts it. |
| `pcf85063a-device` | config | Bus configuration for a PCF85063A |
| `pcf85063a` | input | Reads and sets the calendar clock of a PCF85063A low-power I²C RTC and reports its oscillator-stop flag. Fixed address 0x51 . |
| `pcf8523-device` | config | Bus configuration for a PCF8523 |
| `pcf8523` | input | Reads and sets the calendar clock of a PCF8523 low-power I²C RTC, and reports its battery backup status. Fixed address 0x68 . |
| `pcf8563-device` | config | I²C bus and address for a PCF8563 |
| `pcf8563` | input | Reads and sets the calendar clock of an NXP PCF8563 real-time clock and reports its voltage-low flag. Fixed address 0x51 . |
| `pcf8573-device` | config | I²C bus and address for a PCF8573 |
| `pcf8573` | input | Reads and sets the clock of an NXP (Philips) PCF8573 clock/calendar and reports its power-fail flag. The chip counts minutes, hours, days and months only: there is no seconds, weekday or year register. |

## Links

- [GitHub](https://github.com/tuhde/Periph)
- [periph JS driver](https://www.npmjs.com/package/periph)
