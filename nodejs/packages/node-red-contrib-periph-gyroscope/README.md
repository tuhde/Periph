# node-red-contrib-periph-gyroscope

Node-RED nodes for gyroscope chips: FXAS21002C, ITG3200, L3G4200D, L3GD20H — part of the [Periph](https://github.com/tuhde/Periph) library.

**Supported chips (4):** FXAS21002C, ITG3200, L3G4200D, L3GD20H.

Each chip has a sensor/actuator node plus a shared `-device` config node that holds the bus settings. Importable example flows are in [`examples/`](https://github.com/tuhde/Periph/tree/main/nodejs/packages/node-red-contrib-periph-gyroscope/examples).

## Install

Open Node-RED, go to **Manage Palette → Install** and search for `node-red-contrib-periph-gyroscope`.

Or from the command line in your Node-RED user directory:

```sh
npm install node-red-contrib-periph-gyroscope
```

## Nodes

| Node | Kind | Description |
|------|------|-------------|
| `fxas21002c-device` | config | Bus configuration for a FXAS21002C |
| `fxas21002c` | input | Reads angular rate on the X, Y, and Z axes and the die temperature from an FXAS21002C MEMS gyroscope. |
| `itg3200-device` | config | I²C bus and address for an ITG3200 |
| `itg3200` | input | Reads the angular rates and die temperature from an ITG3200 three-axis gyroscope over I²C. |
| `l3g4200d-device` | config | Bus configuration for a L3G4200D |
| `l3g4200d` | input | Reads angular rate on the X, Y, and Z axes from an L3G4200D MEMS gyroscope. |
| `l3gd20h-device` | config | Bus configuration for a L3GD20H |
| `l3gd20h` | input | Reads angular rate on the X, Y, and Z axes from an L3GD20H (or L3GD20) MEMS gyroscope. |

## Links

- [GitHub](https://github.com/tuhde/Periph)
- [periph JS driver](https://www.npmjs.com/package/periph)
