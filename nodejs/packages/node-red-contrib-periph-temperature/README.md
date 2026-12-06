# node-red-contrib-periph-temperature

Node-RED nodes for temperature sensor chips: LM75B, MCP9808, MLX90614, MLX90632, MLX90640, STDS75, TMP007, TMP102, TMP117 — part of the [Periph](https://github.com/tuhde/Periph) library.

**Supported chips (9):** LM75B, MCP9808, MLX90614, MLX90632, MLX90640, STDS75, TMP007, TMP102, TMP117.

Each chip has a sensor/actuator node plus a shared `-device` config node that holds the bus settings. Importable example flows are in [`examples/`](https://github.com/tuhde/Periph/tree/main/nodejs/packages/node-red-contrib-periph-temperature/examples).

## Install

Open Node-RED, go to **Manage Palette → Install** and search for `node-red-contrib-periph-temperature`.

Or from the command line in your Node-RED user directory:

```sh
npm install node-red-contrib-periph-temperature
```

## Nodes

| Node | Kind | Description |
|------|------|-------------|
| `lm75b-device` | config | I²C bus and address for a LM75B |
| `lm75b` | input | Reads the temperature from an LM75B digital temperature sensor and thermal watchdog over I²C. |
| `mcp9808-device` | config | I²C bus and address for a MCP9808 |
| `mcp9808` | input | Reads the ambient temperature from an MCP9808 ±0.5 °C digital temperature sensor over I²C, and optionally reports its TUPPER/TLOWER/TCRIT boundary alerts. |
| `mlx90614-device` | config | I²C bus and address for a MLX90614 |
| `mlx90614` | input | Reads the object and ambient temperature from an MLX90614 infra-red thermometer over SMBus (I²C with PEC). |
| `mlx90632-device` | config | I²C bus and address for a MLX90632 |
| `mlx90632` | input | Reads the object and ambient (sensor) temperature from an MLX90632 far-infrared thermometer over I²C (16-bit register addresses). |
| `mlx90640-device` | config | I²C bus and address for a MLX90640 |
| `mlx90640` | input | Reads a complete 24 × 32 thermal image from an MLX90640 far-infrared thermal array over I²C (16-bit register addresses) and computes every pixel temperature with the factory calibration. |
| `stds75-device` | config | I²C bus and address for a STDS75 |
| `stds75` | input | Reads the temperature from an STDS75 digital temperature sensor and thermal watchdog over I²C. |
| `tmp007-device` | config | I²C bus and address for a TMP007 |
| `tmp007` | input | Reads the object (infrared) and die temperature from a TMP007 contactless infrared thermopile sensor over I²C. |
| `tmp102-device` | config | I²C bus and address for a TMP102 |
| `tmp102` | input | Reads the temperature from a TMP102 12-bit digital temperature sensor over I²C. |
| `tmp117-device` | config | I²C bus and address for a TMP117 |
| `tmp117` | input | Reads the temperature from a TMP117 ±0.1 °C high-accuracy digital temperature sensor over I²C, and optionally reports its THIGH/TLOW limit alerts. |

## Links

- [GitHub](https://github.com/tuhde/Periph)
- [periph JS driver](https://www.npmjs.com/package/periph)
