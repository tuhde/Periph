# node-red-contrib-periph-comms

Node-RED nodes for communications peripheral chips: MCP2515, RDA5807M, RFM9X, SI4703, SX1272, TEA5767 — part of the [Periph](https://github.com/tuhde/Periph) library.

**Supported chips (6):** MCP2515, RDA5807M, RFM9X, SI4703, SX1272, TEA5767.

Each chip has a sensor/actuator node plus a shared `-device` config node that holds the bus settings. Importable example flows are in [`examples/`](https://github.com/tuhde/Periph/tree/main/nodejs/packages/node-red-contrib-periph-comms/examples).

## Install

Open Node-RED, go to **Manage Palette → Install** and search for `node-red-contrib-periph-comms`.

Or from the command line in your Node-RED user directory:

```sh
npm install node-red-contrib-periph-comms
```

## Nodes

| Node | Kind | Description |
|------|------|-------------|
| `mcp2515-device` | config | Bus configuration for a MCP2515 |
| `mcp2515` | input | Sends and receives CAN 2.0B frames with the Microchip MCP2515 stand-alone CAN controller over SPI. Supports standard (11-bit) and extended (29-bit) identifiers and 0–8 byte payloads. |
| `rda5807m-device` | config | I²C bus and address for a RDA5807M |
| `rda5807m` | input | Controls an RDA5807M single-chip FM stereo radio tuner over I&sup2;C: tune, seek, volume, and mute, with frequency/signal status on every trigger. |
| `rfm9x-device` | config | Bus configuration for a RFM9X |
| `rfm9x` | input | Sends and receives LoRa packets with the HopeRF RFM95/96/97/98W transceiver module over SPI. |
| `si4703-device` | config | I²C bus and address for a SI4703 |
| `si4703` | input | Controls a Si4702/Si4703 FM stereo radio tuner over I&sup2;C: tune, seek, volume and mute, with frequency, signal and (Si4703) RDS status on every trigger. |
| `sx1272-device` | config | Bus configuration for a SX1272 |
| `sx1272` | input | Sends and receives LoRa packets with the Semtech SX1272 / SX1273 transceiver (860–1020 MHz) over SPI. |
| `tea5767-device` | config | I²C bus and address for a TEA5767 |
| `tea5767` | input | Controls a TEA5767 single-chip FM stereo radio over I&sup2;C: tune, seek, mute, mono and standby, with frequency/signal status on every trigger. |

## Links

- [GitHub](https://github.com/tuhde/Periph)
- [periph JS driver](https://www.npmjs.com/package/periph)
