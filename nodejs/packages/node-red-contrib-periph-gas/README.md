# node-red-contrib-periph-gas

Node-RED nodes for gas sensor chips: CCS811, ENS160, RRH46410, RRH62000, SCD30, SCD40, SCD41, SGP30, SGP40, SPS30 — part of the [Periph](https://github.com/tuhde/Periph) library.

**Supported chips (10):** CCS811, ENS160, RRH46410, RRH62000, SCD30, SCD40, SCD41, SGP30, SGP40, SPS30.

Each chip has a sensor/actuator node plus a shared `-device` config node that holds the bus settings. Importable example flows are in [`examples/`](https://github.com/tuhde/Periph/tree/main/nodejs/packages/node-red-contrib-periph-gas/examples).

## Install

Open Node-RED, go to **Manage Palette → Install** and search for `node-red-contrib-periph-gas`.

Or from the command line in your Node-RED user directory:

```sh
npm install node-red-contrib-periph-gas
```

## Nodes

| Node | Kind | Description |
|------|------|-------------|
| `ccs811-device` | config | I²C bus and address for a CCS811 |
| `ccs811` | input | Reads equivalent CO₂ (eCO₂) and total VOC (TVOC) from a ScioSense CCS811 over I²C (address 0x5A or 0x5B), one sample per message. |
| `ens160-device` | config | Bus configuration for an ENS160 |
| `ens160` | input | Reads air quality (AQI, TVOC, eCO2) from an ENS160 digital multi-gas sensor. |
| `rrh46410-device` | config | Bus configuration for a RRH46410 |
| `rrh46410` | input | Reads the indoor air quality (IAQ index, TVOC, ethanol equivalent, eCO₂ and relative IAQ) from a Renesas RRH46410 gas sensor module over I²C (address 0x38), one result per message. |
| `rrh62000-device` | config | Bus configuration for a RRH62000 |
| `rrh62000` | input | Reads particulate matter, temperature, humidity, TVOC, estimated CO₂ and the IAQ index from a Renesas RRH62000 air-quality module over I²C (address 0x69), one sample per message. |
| `scd30-device` | config | Bus configuration for a SCD30 |
| `scd30` | input | Reads CO₂, temperature and humidity from a Sensirion SCD30 NDIR CO₂ sensor module over I²C (address 0x61), one sample per message. |
| `scd40-device` | config | Bus configuration for a SCD40 |
| `scd40` | input | Reads CO₂, temperature and humidity from a Sensirion SCD40 photoacoustic CO₂ sensor over I²C (address 0x62), one sample per message. |
| `scd41-device` | config | Bus configuration for a SCD41 |
| `scd41` | input | Reads CO₂, temperature and humidity from a Sensirion SCD41 photoacoustic CO₂ sensor over I²C (address 0x62), one sample per message. |
| `sgp30-device` | config | Bus configuration for a SGP30 |
| `sgp30` | input | Reads TVOC and CO₂eq from a Sensirion SGP30 MOx gas sensor over I²C (address 0x58), one measurement per message. |
| `sgp40-device` | config | Bus configuration for a SGP40 |
| `sgp40` | input | Reads the raw VOC signal and the VOC Index from a Sensirion SGP40 MOx sensor over I²C (address 0x59), one measurement per message. |
| `sps30-device` | config | Bus configuration for a SPS30 |
| `sps30` | input | Reads particulate matter mass and number concentrations from a Sensirion SPS30 laser sensor over I²C (address 0x69). The measurement (and the fan) starts at deploy; one new sample is available per second. |

## Links

- [GitHub](https://github.com/tuhde/Periph)
- [periph JS driver](https://www.npmjs.com/package/periph)
