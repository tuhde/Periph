# Chip Spec: LSM6DSL

**Manufacturer:** STMicroelectronics  
**Datasheet:** `datasheets/imu/lsm6dsl.pdf`  
**Category:** `imu`  
**Transports:** I²C, SPI (4-wire and 3-wire)

## Overview

The LSM6DSL ("iNEMO inertial module") is a 6-axis inertial measurement unit in a 2.5 × 3 × 0.83 mm 14-pin LGA package: a 3-axis MEMS accelerometer (±2 / ±4 / ±8 / ±16 *g*, 16-bit) and a 3-axis MEMS gyroscope (±125 / ±250 / ±500 / ±1000 / ±2000 dps, 16-bit) with independent power modes and output data rates (12.5 Hz … 6.66 kHz; accelerometer also 1.6 Hz low power), plus a 16-bit temperature sensor. A 4 kB FIFO (gyroscope, accelerometer, temperature, step counter / timestamp, optional external-sensor data sets with per-set decimation), two interrupt pins, and an embedded function block (pedometer / step detector, tilt, significant motion, free-fall, wake-up, single/double tap, 4D/6D orientation, activity/inactivity) are included. The host interface is I²C (≤ 400 kHz) or 3-/4-wire SPI (≤ 10 MHz). Supply is 1.71–3.6 V (VDD) with 1.62–3.6 V I/O (VDD_IO). Typical uses: wearables, step counting and gesture detection, orientation and tilt, vibration and free-fall detection, IoT motion sensing.

The I²C master (sensor hub, "Mode 2" pin configuration), the external-sensor data sets, hard-/soft-iron magnetometer correction, sensor synchronisation, DEN (data-enable) stamping, and wrist-tilt are not covered; the device is used in "Mode 1" (host interface only).

## Transport Configuration

### I²C
- **Address:** `0x6A` (SDO/SA0 = GND) — `0x6B` (SDO/SA0 = VDD_IO)
- **Max clock:** 400 kHz (standard and fast mode)
- **Identity register:** `0x0F` = `0x6A` (`WHO_AM_I`)
- **Probe safety:** `register_pointer` — the first data byte after the slave address selects the register pointer, so a 1-byte write only moves the pointer

The interface is selected by the `CS` pin: `CS` high = I²C enabled (SPI idle), `CS` low = SPI. Slave address: `110101x` with `x` = SDO/SA0 (datasheet Tables 12–13: `0xD4/D5` for SA0 = GND, `0xD6/D7` for SA0 = VDD_IO as 8-bit write/read bytes). Both bus lines need external pull-ups to VDD_IO. Register auto-increment on multi-byte access is controlled by `CTRL3_C.IF_INC` (reset value 1).

### SPI
- **Mode:** CPOL=1 CPHA=1 (Mode 3) — the chip supports Mode 0 and Mode 3; the driver uses Mode 3 like the other IMUs
- **Max clock:** 10 MHz
- **Bit order:** MSB first
- **CS active:** low
- **Register addressing:** read bit `0x80` (bit 7 = 1 for read, 0 for write; address in bits 6:0); multi-byte bit none — burst transfers auto-increment the address while `CTRL3_C.IF_INC` = 1 (reset value 1) — see `specs/feature_register_access_design.md` §4
- **4-wire vs 3-wire:** `CTRL3_C.SIM` = 0 (default) selects 4-wire (SDI, SDO separate); `SIM` = 1 selects 3-wire (bidirectional SDI/O). The driver supports 4-wire; 3-wire needs a host bus that can turn the data line around and is not exposed as a driver option.

`CTRL4_C.I2C_disable` = 1 turns the I²C block off (SPI only). The driver leaves it at 0.

## Pin Configuration

| Pin | Active | Notes |
|-----|--------|-------|
| INT1 | programmable (reset: high), push-pull (reset) | Interrupt 1: data ready, FIFO flags, step detector, significant motion, boot, and (via `MD1_CFG`) wake-up, free-fall, tap, 6D, tilt, inactivity, timer |
| INT2 | programmable (reset: high), push-pull (reset) | Interrupt 2: data ready (incl. temperature), FIFO flags, step-count overflow / delta, and (via `MD2_CFG`) wake-up, free-fall, tap, 6D, tilt, inactivity, iron-end |
| SDO / SA0 | — | I²C address LSB (I²C) or SPI data out (4-wire SPI) |
| CS | low | Chip select; high selects I²C |

Both pins are output-only in the driver's configuration (Mode 1); the pad polarity is selected with `CTRL3_C.H_LACTIVE` (0 = active high) and the output type with `CTRL3_C.PP_OD` (0 = push-pull, 1 = open-drain, needs an external pull-up). With `CTRL4_C.INT2_on_INT1` = 1 every interrupt source is OR-ed onto INT1. In Mode 1 the auxiliary master pins (MSCL, MSDA, MDRDY) are left unconnected as in the datasheet's application circuit.

## Register Map

All registers are 8 bits wide; 16-bit quantities are stored low byte first (`_L` at the lower address) when `CTRL3_C.BLE` = 0 (reset value, always used by the driver).

| Address | Name | R/W | Reset | Description |
|---------|------|-----|-------|-------------|
| `0x01` | `FUNC_CFG_ACCESS` | R/W | `0x00` | Embedded-function register bank access (bit 7 `FUNC_CFG_EN`, bit 6 `FUNC_CFG_EN_B`; all other bits must stay 0) |
| `0x04` | `SENSOR_SYNC_TIME_FRAME` | R/W | `0x00` | Sensor sync time frame (not used; keep 0) |
| `0x05` | `SENSOR_SYNC_RES_RATIO` | R/W | `0x00` | Sensor sync resolution ratio (not used; keep 0) |
| `0x06` | `FIFO_CTRL1` | R/W | `0x00` | FIFO threshold `FTH[7:0]` |
| `0x07` | `FIFO_CTRL2` | R/W | `0x00` | Pedometer/timestamp FIFO enables, temperature in FIFO, `FTH[10:8]` |
| `0x08` | `FIFO_CTRL3` | R/W | `0x00` | Gyroscope and accelerometer FIFO decimation |
| `0x09` | `FIFO_CTRL4` | R/W | `0x00` | Stop on threshold, MSByte-only storage, 3rd/4th data-set decimation |
| `0x0A` | `FIFO_CTRL5` | R/W | `0x00` | FIFO ODR and mode |
| `0x0B` | `DRDY_PULSE_CFG_G` | R/W | `0x00` | Pulsed data-ready (75 µs), wrist-tilt on INT2 |
| `0x0D` | `INT1_CTRL` | R/W | `0x00` | INT1 source enables |
| `0x0E` | `INT2_CTRL` | R/W | `0x00` | INT2 source enables |
| `0x0F` | `WHO_AM_I` | R | `0x6A` | Device identifier |
| `0x10` | `CTRL1_XL` | R/W | `0x00` | Accelerometer ODR, full scale, filter bandwidth |
| `0x11` | `CTRL2_G` | R/W | `0x00` | Gyroscope ODR, full scale |
| `0x12` | `CTRL3_C` | R/W | `0x04` | Reboot, BDU, interrupt polarity / type, SPI mode, `IF_INC`, endianness, soft reset |
| `0x13` | `CTRL4_C` | R/W | `0x00` | Gyroscope sleep, `INT2_on_INT1`, I²C disable, gyroscope LPF1 enable |
| `0x14` | `CTRL5_C` | R/W | `0x00` | Rounding, accelerometer / gyroscope self-test |
| `0x15` | `CTRL6_C` | R/W | `0x00` | Accelerometer high-performance disable, offset weight, gyroscope LPF1 bandwidth, DEN trigger |
| `0x16` | `CTRL7_G` | R/W | `0x00` | Gyroscope high-performance disable, gyroscope high-pass filter, rounding status |
| `0x17` | `CTRL8_XL` | R/W | `0x00` | Accelerometer LPF2 / high-pass / slope filter configuration |
| `0x18` | `CTRL9_XL` | R/W | `0x00` | DEN stamping (the datasheet shows reset `0x00`; the DEN_X/Y/Z bit description says default 1 — unused by the driver) |
| `0x19` | `CTRL10_C` | R/W | `0x00` | Embedded-function enables (`FUNC_EN`, pedometer, tilt, significant motion), timestamp enable, pedometer reset |
| `0x1A` | `MASTER_CONFIG` | R/W | `0x00` | Sensor-hub I²C master (not used; keep 0) |
| `0x1B` | `WAKE_UP_SRC` | R | — | Free-fall, sleep, wake-up source flags (reading clears latched flags) |
| `0x1C` | `TAP_SRC` | R | — | Tap source flags (reading clears latched flags) |
| `0x1D` | `D6D_SRC` | R | — | 4D/6D orientation source flags (reading clears latched flags) |
| `0x1E` | `STATUS_REG` | R | — | New-data flags (temperature, gyroscope, accelerometer) |
| `0x20`–`0x21` | `OUT_TEMP_L`, `OUT_TEMP_H` | R | — | Temperature |
| `0x22`–`0x27` | `OUTX_L_G` … `OUTZ_H_G` | R | — | Angular rate X, Y, Z |
| `0x28`–`0x2D` | `OUTX_L_XL` … `OUTZ_H_XL` | R | — | Acceleration X, Y, Z |
| `0x2E`–`0x39`, `0x4D`–`0x52` | `SENSORHUB1_REG` … `SENSORHUB18_REG` | R | — | Sensor-hub data (not used) |
| `0x3A` | `FIFO_STATUS1` | R | — | `DIFF_FIFO[7:0]`: unread FIFO words |
| `0x3B` | `FIFO_STATUS2` | R | — | Watermark, overrun, smart-full, empty flags, `DIFF_FIFO[10:8]` |
| `0x3C` | `FIFO_STATUS3` | R | — | `FIFO_PATTERN[7:0]` |
| `0x3D` | `FIFO_STATUS4` | R | — | `FIFO_PATTERN[9:8]` |
| `0x3E`–`0x3F` | `FIFO_DATA_OUT_L`, `FIFO_DATA_OUT_H` | R | — | FIFO word output |
| `0x40`–`0x42` | `TIMESTAMP0_REG` … `TIMESTAMP2_REG` | R (`0x42` R/W) | — | 24-bit timestamp; writing `0xAA` to `0x42` resets it |
| `0x49`–`0x4A` | `STEP_TIMESTAMP_L`, `STEP_TIMESTAMP_H` | R | — | Timestamp of the last detected step |
| `0x4B`–`0x4C` | `STEP_COUNTER_L`, `STEP_COUNTER_H` | R | — | 16-bit pedometer step count |
| `0x53` | `FUNC_SRC1` | R | — | Step / significant-motion / tilt source flags |
| `0x54` | `FUNC_SRC2` | R | — | Wrist tilt, sensor-hub NACK flags (not used) |
| `0x55` | `WRIST_TILT_IA` | R | — | Wrist-tilt axis flags (not used) |
| `0x58` | `TAP_CFG` | R/W | `0x00` | Basic-interrupt enable, inactivity, slope/HP filter select, tap axis enables, latched interrupt |
| `0x59` | `TAP_THS_6D` | R/W | `0x00` | 4D enable, 6D threshold, tap threshold |
| `0x5A` | `INT_DUR2` | R/W | `0x00` | Double-tap gap, quiet time, shock duration |
| `0x5B` | `WAKE_UP_THS` | R/W | `0x00` | Single/double-tap select, wake-up threshold |
| `0x5C` | `WAKE_UP_DUR` | R/W | `0x00` | Free-fall duration MSB, wake-up duration, timer resolution, sleep duration |
| `0x5D` | `FREE_FALL` | R/W | `0x00` | Free-fall duration, free-fall threshold |
| `0x5E` | `MD1_CFG` | R/W | `0x00` | Function routing to INT1 |
| `0x5F` | `MD2_CFG` | R/W | `0x00` | Function routing to INT2 |
| `0x60`–`0x61` | `MASTER_CMD_CODE`, `SENS_SYNC_SPI_ERROR_CODE` | R/W | `0x00` | Sensor sync (not used) |
| `0x66`–`0x6B` | `OUT_MAG_RAW_X_L` … `OUT_MAG_RAW_Z_H` | R | — | External magnetometer raw data (not used) |
| `0x73` | `X_OFS_USR` | R/W | `0x00` | Accelerometer X user offset (signed) |
| `0x74` | `Y_OFS_USR` | R/W | `0x00` | Accelerometer Y user offset (signed) |
| `0x75` | `Z_OFS_USR` | R/W | `0x00` | Accelerometer Z user offset (signed) |

Registers `0x00`, `0x02`–`0x03`, `0x0C`, `0x1F`, `0x43`–`0x48`, `0x56`–`0x57`, `0x62`–`0x65`, `0x6C`–`0x72` and `0x76`–`0x7F` are reserved; the driver never writes them. Reserved bits inside writable registers must be written as 0 (the datasheet footnote "this bit must be set to 0 for the correct operation of the device").

### Embedded-function registers, bank A

Reachable only while `FUNC_CFG_ACCESS` = `0x80` (`FUNC_CFG_EN` = 1, `FUNC_CFG_EN_B` = 0); the normal register map is not visible in that state. **All modifications must be made with the device in power-down mode** (both sensors off, datasheet §10). Bank B (`FUNC_CFG_EN_B` = 1) holds only magnetometer / sensor-hub registers and is not used.

| Address | Name | R/W | Reset | Description |
|---------|------|-----|-------|-------------|
| `0x0F` | `CONFIG_PEDO_THS_MIN` | R/W | `0x10` | Bit 7 `PEDO_FS` (0 = 2 *g* data, 1 = 4 *g* data), bits 4:0 `ths_min` minimum peak threshold |
| `0x13` | `SM_THS` | R/W | `0x06` | Significant-motion threshold (8 bits) |
| `0x14` | `PEDO_DEB_REG` | R/W | `0x6E` | Bits 7:3 `DEB_TIME` (× 80 ms), bits 2:0 `DEB_STEP` (minimum steps before counting) |
| `0x15` | `STEP_COUNT_DELTA` | R/W | `0x00` | Step-delta period (1 LSB = 1.6384 s, not used by the driver) |

The remaining bank-A registers (`0x02`–`0x0E` sensor-hub slave configuration, `0x24`–`0x2C` soft-iron matrix) are not used. The datasheet states that registers loaded at boot should not be changed.

### Bit Fields

#### `CTRL1_XL` (`0x10`) — accelerometer

| Bits | Name | Description |
|------|------|-------------|
| 7:4 | ODR_XL | Output data rate code, see ODR table (0 = power-down) |
| 3:2 | FS_XL | 0 = ±2 *g*, 1 = ±16 *g*, 2 = ±4 *g*, 3 = ±8 *g* (note the non-monotonic coding) |
| 1 | LPF1_BW_SEL | Accelerometer digital LPF1 bandwidth selection (see `CTRL8_XL` table) |
| 0 | BW0_XL | Analog chain bandwidth for ODR ≥ 1.67 kHz: 0 = 1.5 kHz, 1 = 400 Hz |

#### `CTRL2_G` (`0x11`) — gyroscope

| Bits | Name | Description |
|------|------|-------------|
| 7:4 | ODR_G | Output data rate code, see ODR table (0 = power-down; code 11 not available) |
| 3:2 | FS_G | 0 = ±250, 1 = ±500, 2 = ±1000, 3 = ±2000 dps |
| 1 | FS_125 | 1 = ±125 dps (overrides `FS_G`) |
| 0 | — | Reserved (0) |

#### Output data rate codes (`ODR_XL`, `ODR_G`)

| Code | Rate | Accelerometer `XL_HM_MODE` = 0 | `XL_HM_MODE` = 1 | Gyroscope `G_HM_MODE` = 0 | `G_HM_MODE` = 1 |
|------|------|-------------------------------|------------------|---------------------------|-----------------|
| 0 | power-down | — | — | — | — |
| 1 | 12.5 Hz | high performance | low power | high performance | low power |
| 2 | 26 Hz | high performance | low power | high performance | low power |
| 3 | 52 Hz | high performance | low power | high performance | low power |
| 4 | 104 Hz | high performance | normal | high performance | normal |
| 5 | 208 Hz | high performance | normal | high performance | normal |
| 6 | 416 Hz | high performance | high performance | high performance | high performance |
| 7 | 833 Hz | high performance | high performance | high performance | high performance |
| 8 | 1.66 kHz | high performance | high performance | high performance | high performance |
| 9 | 3.33 kHz | high performance | high performance | high performance | high performance |
| 10 | 6.66 kHz | high performance | high performance | high performance | high performance |
| 11 | 1.6 Hz | 12.5 Hz (high performance) | low power only | not available | not available |
| 12–15 | — | not allowed | not allowed | not allowed | not allowed |

Accelerometer code 11 (`0b1011`) is 1.6 Hz in low-power mode only; with `XL_HM_MODE` = 0 the chip runs it as 12.5 Hz high performance (datasheet Table 52).

#### `CTRL3_C` (`0x12`)

| Bits | Name | Description |
|------|------|-------------|
| 7 | BOOT | 1 = reboot memory content (not used by the driver) |
| 6 | BDU | 1 = block data update: output registers are not updated until both bytes are read (the driver sets it) |
| 5 | H_LACTIVE | 0 = interrupt pads active high, 1 = active low |
| 4 | PP_OD | 0 = push-pull, 1 = open-drain |
| 3 | SIM | 0 = 4-wire SPI, 1 = 3-wire SPI |
| 2 | IF_INC | 1 = register address auto-increments on multi-byte access (reset value 1; the driver keeps it set) |
| 1 | BLE | 0 = little-endian (LSB at lower address), 1 = big-endian |
| 0 | SW_RESET | 1 = soft reset; self-clearing |

#### `CTRL4_C` (`0x13`)

| Bits | Name | Description |
|------|------|-------------|
| 7 | DEN_XL_EN | DEN extension to accelerometer (not used) |
| 6 | SLEEP | 1 = gyroscope sleep mode (gyroscope powered but not producing data) |
| 5 | INT2_on_INT1 | 1 = all interrupt signals OR-ed on INT1 |
| 4 | DEN_DRDY_INT1 | DEN data-ready on INT1 (not used) |
| 3 | DRDY_MASK | 1 = data-available timer enabled (masks data ready during filter settling) |
| 2 | I2C_disable | 1 = I²C block disabled |
| 1 | LPF1_SEL_G | 1 = gyroscope digital LPF1 enabled (bandwidth from `CTRL6_C.FTYPE`) |
| 0 | — | Reserved (0) |

#### `CTRL5_C` (`0x14`)

| Bits | Name | Description |
|------|------|-------------|
| 7:5 | ROUNDING | Circular burst-mode (rounding) read pattern, 0 = none (not used) |
| 4 | DEN_LH | DEN active level (not used) |
| 3:2 | ST_G | Gyroscope self-test: 00 = off, 01 = positive sign, 11 = negative sign, 10 not allowed |
| 1:0 | ST_XL | Accelerometer self-test: 00 = off, 01 = positive sign, 10 = negative sign, 11 not allowed |

#### `CTRL6_C` (`0x15`)

| Bits | Name | Description |
|------|------|-------------|
| 7:5 | TRIG_EN, LVL_EN, LVL2_EN | DEN trigger modes (not used; keep 000) |
| 4 | XL_HM_MODE | 1 = accelerometer high-performance mode **disabled** (low-power / normal modes) |
| 3 | USR_OFF_W | Offset weight of `X/Y/Z_OFS_USR`: 0 = 2⁻¹⁰ *g*/LSB, 1 = 2⁻⁶ *g*/LSB |
| 2 | — | Reserved (0) |
| 1:0 | FTYPE | Gyroscope LPF1 bandwidth selection (below) |

Gyroscope LPF1 bandwidth (`FTYPE`), by gyroscope ODR:

| `FTYPE` | 800 Hz | 1.6 kHz | 3.3 kHz | 6.6 kHz |
|---------|--------|---------|---------|---------|
| 0 | 245 Hz | 315 Hz | 343 Hz | 351 Hz |
| 1 | 195 Hz | 224 Hz | 234 Hz | 237 Hz |
| 2 | 155 Hz | 168 Hz | 172 Hz | 173 Hz |
| 3 | 293 Hz | 505 Hz | 925 Hz | 937 Hz |

#### `CTRL7_G` (`0x16`)

| Bits | Name | Description |
|------|------|-------------|
| 7 | G_HM_MODE | 1 = gyroscope high-performance mode **disabled** |
| 6 | HP_EN_G | 1 = gyroscope digital high-pass filter enabled (high-performance mode only) |
| 5:4 | HPM_G | High-pass cutoff: 0 = 16 mHz, 1 = 65 mHz, 2 = 260 mHz, 3 = 1.04 Hz |
| 3 | — | Reserved (0) |
| 2 | ROUNDING_STATUS | Rounding on `WAKE_UP_SRC`, `TAP_SRC`, `D6D_SRC`, `STATUS_REG`, `FUNC_SRC` (not used) |
| 1:0 | — | Reserved (0) |

#### `CTRL8_XL` (`0x17`)

| Bits | Name | Description |
|------|------|-------------|
| 7 | LPF2_XL_EN | 1 = accelerometer LPF2 selected |
| 6:5 | HPCF_XL | LPF2 / high-pass cutoff configuration (below) |
| 4 | HP_REF_MODE | 1 = high-pass reference mode (the first output sample after enabling must be discarded) |
| 3 | INPUT_COMPOSITE | 0 = ODR/2 low-pass filtered input to the composite filter (low latency), 1 = ODR/4 (low noise) |
| 2 | HP_SLOPE_XL_EN | 1 = high-pass / slope path, 0 = low-pass path |
| 1 | — | Reserved (0) |
| 0 | LOW_PASS_ON_6D | 1 = LPF2 on the 6D function |

Accelerometer bandwidth (datasheet Table 73): with `LPF2_XL_EN` = 0 the bandwidth is ODR/2 (`LPF1_BW_SEL` = 0) or ODR/4 (= 1). With `LPF2_XL_EN` = 1 and `HP_SLOPE_XL_EN` = 0: `HPCF_XL` 0 → ODR/50, 1 → ODR/100, 2 → ODR/9 (INPUT_COMPOSITE 0: low latency) or the low-noise variant (INPUT_COMPOSITE 1), 3 → ODR/400. With `HP_SLOPE_XL_EN` = 1 (high-pass path): `HPCF_XL` 0 → slope filter ODR/4, 1 → ODR/100, 2 → ODR/9, 3 → ODR/400.

#### `CTRL10_C` (`0x19`)

| Bits | Name | Description |
|------|------|-------------|
| 7 | WRIST_TILT_EN | Wrist-tilt algorithm (not used) |
| 6 | — | Reserved (0) |
| 5 | TIMER_EN | 1 = timestamp counter enabled |
| 4 | PEDO_EN | 1 = pedometer enabled (needs `FUNC_EN`) |
| 3 | TILT_EN | 1 = tilt calculation enabled (needs `FUNC_EN`) |
| 2 | FUNC_EN | 1 = embedded functions (pedometer, tilt, significant motion, sensor hub) and the accelerometer filter functions enabled |
| 1 | PEDO_RST_STEP | 1 = reset the step counter (must be cleared again by the host) |
| 0 | SIGN_MOTION_EN | 1 = significant-motion detection enabled (needs `FUNC_EN`) |

#### `STATUS_REG` (`0x1E`)

| Bits | Name | Description |
|------|------|-------------|
| 2 | TDA | New temperature data |
| 1 | GDA | New gyroscope data |
| 0 | XLDA | New accelerometer data |

#### FIFO registers

`FIFO_CTRL2` (`0x07`): bit 7 `TIMER_PEDO_FIFO_EN` (step counter + timestamp as 4th data set), bit 6 `TIMER_PEDO_FIFO_DRDY` (0 = write on data ready, 1 = write on each step), bit 3 `FIFO_TEMP_EN` (temperature as 4th data set), bits 2:0 `FTH[10:8]`.

`FIFO_CTRL3` (`0x08`): bits 5:3 `DEC_FIFO_GYRO`, bits 2:0 `DEC_FIFO_XL`. `FIFO_CTRL4` (`0x09`): bit 7 `STOP_ON_FTH` (FIFO depth limited to the threshold), bit 6 `ONLY_HIGH_DATA` (store MSByte only), bits 5:3 `DEC_DS4_FIFO`, bits 2:0 `DEC_DS3_FIFO`. Decimation codes (all four fields): 0 = data set not stored, 1 = no decimation, 2 = ÷2, 3 = ÷3, 4 = ÷4, 5 = ÷8, 6 = ÷16, 7 = ÷32.

`FIFO_CTRL5` (`0x0A`): bits 6:3 `ODR_FIFO`, bits 2:0 `FIFO_MODE`.

| `ODR_FIFO` | 0 | 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 | 9 | 10 |
|------------|---|---|---|---|---|---|---|---|---|---|----|
| FIFO ODR | disabled | 12.5 Hz | 26 Hz | 52 Hz | 104 Hz | 208 Hz | 416 Hz | 833 Hz | 1.66 kHz | 3.33 kHz | 6.66 kHz |

| `FIFO_MODE` | Behaviour |
|-------------|-----------|
| 0 | Bypass: FIFO off and emptied (also used to reset the FIFO) |
| 1 | FIFO: stops collecting when full |
| 3 | Continuous until the trigger is deasserted, then FIFO mode (trigger: bit in `FUNC_SRC1` / `TAP_SRC` / `WAKE_UP_SRC` / `D6D_SRC`) |
| 4 | Bypass until the trigger is deasserted, then continuous |
| 6 | Continuous: the new sample overwrites the oldest when full |
| 2, 5, 7 | Reserved |

`FIFO_STATUS2` (`0x3B`): bit 7 `WaterM`, bit 6 `OVER_RUN` (FIFO completely filled), bit 5 `FIFO_FULL_SMART` (FIFO will be full at the next ODR), bit 4 `FIFO_EMPTY`, bits 2:0 `DIFF_FIFO[10:8]`. `FIFO_STATUS1` holds `DIFF_FIFO[7:0]`; the unread word count is `(FIFO_STATUS2 & 0x07) << 8 | FIFO_STATUS1`. `FIFO_STATUS4:FIFO_STATUS3` hold the 10-bit `FIFO_PATTERN`, the index of the word the next FIFO read returns.

#### Interrupt routing registers

`INT1_CTRL` (`0x0D`): bit 7 `INT1_STEP_DETECTOR`, 6 `INT1_SIGN_MOT`, 5 `INT1_FULL_FLAG`, 4 `INT1_FIFO_OVR`, 3 `INT1_FTH`, 2 `INT1_BOOT`, 1 `INT1_DRDY_G`, 0 `INT1_DRDY_XL`.

`INT2_CTRL` (`0x0E`): bit 7 `INT2_STEP_DELTA`, 6 `INT2_STEP_COUNT_OV`, 5 `INT2_FULL_FLAG`, 4 `INT2_FIFO_OVR`, 3 `INT2_FTH`, 2 `INT2_DRDY_TEMP`, 1 `INT2_DRDY_G`, 0 `INT2_DRDY_XL`.

`MD1_CFG` (`0x5E`) / `MD2_CFG` (`0x5F`): bit 7 `INACT_STATE`, 6 `SINGLE_TAP`, 5 `WU`, 4 `FF`, 3 `DOUBLE_TAP`, 2 `6D`, 1 `TILT`, 0 `TIMER` (`MD1`) / `IRON` (`MD2`).

`DRDY_PULSE_CFG_G` (`0x0B`): bit 7 `DRDY_PULSED` (0 = data ready latched until the output registers are read, 1 = 75 µs pulses), bit 0 `INT2_WRIST_TILT`.

#### Event configuration registers

`TAP_CFG` (`0x58`): bit 7 `INTERRUPTS_ENABLE` (master enable for 6D/4D, free-fall, wake-up, tap, inactivity), bits 6:5 `INACT_EN` (00 off; 01 accelerometer to 12.5 Hz low power, gyroscope unchanged; 10 accelerometer 12.5 Hz, gyroscope sleep; 11 accelerometer 12.5 Hz, gyroscope power-down), bit 4 `SLOPE_FDS` (0 = slope filter, 1 = high-pass filter on wake-up and activity/inactivity), bits 3:1 `TAP_X_EN` / `TAP_Y_EN` / `TAP_Z_EN`, bit 0 `LIR` (latched interrupt).

`TAP_THS_6D` (`0x59`): bit 7 `D4D_EN` (1 = 4D, Z-axis position detection off), bits 6:5 `SIXD_THS` (0 = 80°, 1 = 70°, 2 = 60°, 3 = 50°), bits 4:0 `TAP_THS` (1 LSB = FS_XL / 2⁵).

`INT_DUR2` (`0x5A`): bits 7:4 `DUR` (maximum gap between two taps: `DUR` = 0 → 16 / ODR_XL, else `DUR` × 32 / ODR_XL), bits 3:2 `QUIET` (quiet time after the first tap: 0 → 2 / ODR_XL, else `QUIET` × 4 / ODR_XL), bits 1:0 `SHOCK` (maximum overthreshold duration: 0 → 4 / ODR_XL, else `SHOCK` × 8 / ODR_XL).

`WAKE_UP_THS` (`0x5B`): bit 7 `SINGLE_DOUBLE_TAP` (0 = single-tap only, 1 = single and double tap), bits 5:0 `WK_THS` (1 LSB = FS_XL / 2⁶).

`WAKE_UP_DUR` (`0x5C`): bit 7 `FF_DUR5`, bits 6:5 `WAKE_DUR` (1 LSB = 1 / ODR_XL), bit 4 `TIMER_HR` (timestamp resolution: 0 = 6.4 ms, 1 = 25 µs), bits 3:0 `SLEEP_DUR` (inactivity time before sleep: 0 → 16 / ODR_XL, else `SLEEP_DUR` × 512 / ODR_XL).

`FREE_FALL` (`0x5D`): bits 7:3 `FF_DUR[4:0]` (6-bit duration with `FF_DUR5`, 1 LSB = 1 / ODR_XL), bits 2:0 `FF_THS` (0 = 156, 1 = 219, 2 = 250, 3 = 312, 4 = 344, 5 = 406, 6 = 469, 7 = 500 mg).

The datasheet's register text renders the exponents of the tap and wake-up thresholds without superscripts ("FS_XL/25", "FS_XL/26"); with 5- and 6-bit fields spanning the full scale these are 2⁵ and 2⁶, which is what this spec and the driver use. **Verify on hardware.**

#### Source registers

| Register | Bits |
|----------|------|
| `WAKE_UP_SRC` (`0x1B`) | 5 `FF_IA`, 4 `SLEEP_STATE_IA`, 3 `WU_IA`, 2 `X_WU`, 1 `Y_WU`, 0 `Z_WU` |
| `TAP_SRC` (`0x1C`) | 6 `TAP_IA`, 5 `SINGLE_TAP`, 4 `DOUBLE_TAP`, 3 `TAP_SIGN` (1 = negative), 2 `X_TAP`, 1 `Y_TAP`, 0 `Z_TAP` |
| `D6D_SRC` (`0x1D`) | 7 `DEN_DRDY`, 6 `D6D_IA`, 5 `ZH`, 4 `ZL`, 3 `YH`, 2 `YL`, 1 `XH`, 0 `XL` |
| `FUNC_SRC1` (`0x53`) | 7 `STEP_COUNT_DELTA_IA`, 6 `SIGN_MOTION_IA`, 5 `TILT_IA`, 4 `STEP_DETECTED`, 3 `STEP_OVERFLOW`, 2 `HI_FAIL`, 1 `SI_END_OP`, 0 `SENSORHUB_END_OP` |

## Initialization Sequence

1. Power up (VDD, VDD_IO within 1.71–3.6 V / 1.62–3.6 V). Wait ≥ 35 ms (turn-on time, datasheet Table 4) before any register access.
2. Write `CTRL3_C` (`0x12`) ← `0x01` (`SW_RESET`); poll `CTRL3_C` until bit 0 reads 0 (self-clearing; timeout 100 ms) and then wait 35 ms. The datasheet gives no separate soft-reset recovery time; the power-on turn-on time is used as the conservative bound.
3. Read `WHO_AM_I` (`0x0F`); verify it equals `0x6A`, raise a descriptive error otherwise.
4. Write `CTRL3_C` ← `0x44` (`BDU` = 1, `IF_INC` = 1, little-endian, 4-wire SPI, interrupt pads active-high push-pull).
5. Write `CTRL1_XL` (`0x10`) ← `0x40` (104 Hz, ±2 *g*, LPF1 bandwidth ODR/2, analog bandwidth 1.5 kHz) and `CTRL2_G` (`0x11`) ← `0x40` (104 Hz, ±250 dps).
6. `CTRL6_C`, `CTRL7_G` stay at their reset value `0x00` (both sensors in high-performance mode, no high-pass filters).
7. Wait 80 ms before the first read. This datasheet revision specifies no accelerometer / gyroscope start-up or filter-settling time besides the 35 ms turn-on time; 80 ms covers the gyroscope start-up and several output periods at 104 Hz. **The value is driver-chosen; verify on hardware.** Further samples read before the filters settle may be off.

Each configuration register is written one per transaction (the datasheet does not forbid burst writes, but the shadow-register scheme below is simpler with single writes).

## Interrupt

| Property | Value |
|----------|-------|
| INT pins | `INT1` and `INT2`; polarity (`H_LACTIVE`) and output type (`PP_OD`) programmable, reset: active-high push-pull |
| Level | 3 (two interrupt lines, each carrying a selectable group of sources) |
| Condition(s) | data ready (accelerometer, gyroscope on INT1 and INT2; temperature on INT2 only); FIFO threshold, overrun, full (INT1 or INT2); step detector, significant motion (INT1 only); step-count overflow (INT2 only); wake-up, free-fall, single tap, double tap, 6D/4D orientation, tilt, inactivity (INT1 via `MD1_CFG` or INT2 via `MD2_CFG`) |
| Clear mechanism | data ready: latched until the output registers are read (or 75 µs pulse with `DRDY_PULSED`); FIFO flags: follow the FIFO state; event flags (`WAKE_UP_SRC`, `TAP_SRC`, `D6D_SRC`, `FUNC_SRC1`): latched when `TAP_CFG.LIR` = 1 and cleared by reading the source register; self-clearing when `LIR` = 0 |

Multiple sources routed to one pin are OR-ed. `TAP_CFG.INTERRUPTS_ENABLE` must be 1 for wake-up, free-fall, tap, 6D and inactivity to work (the driver sets it when the first such source is configured / enabled). The embedded functions (step detector, tilt, significant motion) additionally need `CTRL10_C.FUNC_EN` = 1 and the accelerometer running.

### Interrupt sources

| Constant | Value | Condition | Routable pins |
|----------|-------|-----------|---------------|
| `SOURCE_DATA_READY_XL` | `0x0001` | `STATUS_REG.XLDA` | INT1, INT2 |
| `SOURCE_DATA_READY_G` | `0x0002` | `STATUS_REG.GDA` | INT1, INT2 |
| `SOURCE_DATA_READY_TEMP` | `0x0004` | `STATUS_REG.TDA` | INT2 only |
| `SOURCE_FIFO_THRESHOLD` | `0x0008` | `FIFO_STATUS2.WaterM` | INT1, INT2 |
| `SOURCE_FIFO_OVERRUN` | `0x0010` | `FIFO_STATUS2.OVER_RUN` | INT1, INT2 |
| `SOURCE_FIFO_FULL` | `0x0020` | `FIFO_STATUS2.FIFO_FULL_SMART` | INT1, INT2 |
| `SOURCE_WAKE_UP` | `0x0040` | `WAKE_UP_SRC.WU_IA` | INT1, INT2 |
| `SOURCE_FREE_FALL` | `0x0080` | `WAKE_UP_SRC.FF_IA` | INT1, INT2 |
| `SOURCE_SLEEP` | `0x0100` | `WAKE_UP_SRC.SLEEP_STATE_IA` (inactivity) | INT1, INT2 |
| `SOURCE_SINGLE_TAP` | `0x0200` | `TAP_SRC.SINGLE_TAP` | INT1, INT2 |
| `SOURCE_DOUBLE_TAP` | `0x0400` | `TAP_SRC.DOUBLE_TAP` | INT1, INT2 |
| `SOURCE_ORIENTATION` | `0x0800` | `D6D_SRC.D6D_IA` | INT1, INT2 |
| `SOURCE_TILT` | `0x1000` | `FUNC_SRC1.TILT_IA` | INT1, INT2 |
| `SOURCE_STEP_DETECTED` | `0x2000` | `FUNC_SRC1.STEP_DETECTED` | INT1 only |
| `SOURCE_SIGNIFICANT_MOTION` | `0x4000` | `FUNC_SRC1.SIGN_MOTION_IA` | INT1 only |
| `SOURCE_STEP_OVERFLOW` | `0x8000` | `FUNC_SRC1.STEP_OVERFLOW` | INT2 only |

`SOURCE_STEP_DETECTED` and `SOURCE_SIGNIFICANT_MOTION` are routed through `INT1_CTRL` only; `SOURCE_STEP_OVERFLOW` through `INT2_CTRL` only (`INT2_STEP_COUNT_OV`); `SOURCE_DATA_READY_TEMP` through `INT2_CTRL` only. Requesting an impossible pin raises an error. (The step-delta and boot interrupt routes are not exposed.)

### Full driver interrupt API

| Method | Signature | Description |
|--------|-----------|-------------|
| `on_interrupt` | `on_interrupt(callback)` | Subscribe on the interrupt pin(s) the user attached; callback receives the status int |
| `off_interrupt` | `off_interrupt()` | Unsubscribe |
| `poll_interrupt` | `poll_interrupt() -> int` | Read `STATUS_REG`, `FIFO_STATUS2`, `WAKE_UP_SRC`, `TAP_SRC`, `D6D_SRC`, `FUNC_SRC1` (the last four are read in one operation each, which clears latched flags) and return the combined status int |
| `enable_interrupt` | `enable_interrupt(source, pin: int=1)` | Route one source to INT1 (`1`) or INT2 (`2`): sets the bit in `INT1_CTRL` / `INT2_CTRL` / `MD1_CFG` / `MD2_CFG`, sets `TAP_CFG.INTERRUPTS_ENABLE` for the basic-interrupt group; event sources must have been configured first |
| `disable_interrupt` | `disable_interrupt(source, pin: int=1)` | Clear the routing bit; `INTERRUPTS_ENABLE` is cleared when no `MD1_CFG` / `MD2_CFG` bit remains set |
| `configure_interrupt_pins` | `configure_interrupt_pins(active_low: bool=False, open_drain: bool=False, latched: bool=False, pulsed_data_ready: bool=False, all_on_int1: bool=False)` | `CTRL3_C.H_LACTIVE` / `PP_OD`, `TAP_CFG.LIR`, `DRDY_PULSE_CFG_G.DRDY_PULSED`, `CTRL4_C.INT2_on_INT1` |

### Status register bit layout (`poll_interrupt()` return value)

The bit layout equals the `SOURCE_*` values above: bit 0 `SOURCE_DATA_READY_XL`, bit 1 `SOURCE_DATA_READY_G`, bit 2 `SOURCE_DATA_READY_TEMP`, bit 3 `SOURCE_FIFO_THRESHOLD`, bit 4 `SOURCE_FIFO_OVERRUN`, bit 5 `SOURCE_FIFO_FULL`, bit 6 `SOURCE_WAKE_UP`, bit 7 `SOURCE_FREE_FALL`, bit 8 `SOURCE_SLEEP`, bit 9 `SOURCE_SINGLE_TAP`, bit 10 `SOURCE_DOUBLE_TAP`, bit 11 `SOURCE_ORIENTATION`, bit 12 `SOURCE_TILT`, bit 13 `SOURCE_STEP_DETECTED`, bit 14 `SOURCE_SIGNIFICANT_MOTION`, bit 15 `SOURCE_STEP_OVERFLOW`.

## Implementation Stages

Each chip is implemented in two stages. The Full class extends Minimal — it inherits everything and adds the rest.

### Minimal

Goal: expose 3-axis acceleration and 3-axis angular rate with no configuration required beyond the connection.

| Operation | Parameters | Returns | Notes |
|-----------|------------|---------|-------|
| `init` | `connection` | — | Runs the Initialization Sequence (reset, `WHO_AM_I` check, ±2 *g*, ±250 dps, 104 Hz); returns after the start-up wait |
| `accel` | — | `(float, float, float)` | Linear acceleration (x, y, z) in m/s²; one 6-byte burst of `0x28`–`0x2D` |
| `gyro` | — | `(float, float, float)` | Angular rate (x, y, z) in rad/s; one 6-byte burst of `0x22`–`0x27` |

**Sensible defaults baked into Minimal:** accelerometer ±2 *g* at 104 Hz and gyroscope ±250 dps at 104 Hz, both in high-performance mode with the default filters, `CTRL3_C` = `0x44` (BDU on, auto-increment on, little-endian, 4-wire SPI, interrupt pads active-high push-pull), FIFO bypass, all interrupt routes off, embedded functions off.

### Full

Goal: expose complete chip functionality. Extends Minimal.

| Operation | Parameters | Returns | Notes |
|-----------|------------|---------|-------|
| `init` | `connection` | — | As Minimal |
| *(inherits Minimal's `accel` / `gyro`)* | | | |
| `accel_raw` / `gyro_raw` | — | `(int, int, int)` | Signed 16-bit counts; one 6-byte burst each |
| `read_all` | — | `(accel, gyro, temp_c)` | One 14-byte burst of `0x20`–`0x2D` (temperature, gyroscope, accelerometer) so all three belong to one sample; accel m/s², gyro rad/s, temperature °C |
| `temperature` | — | `float` | Die temperature in °C |
| `data_ready` | — | `(bool, bool, bool)` | `(accelerometer, gyroscope, temperature)` new-data flags from `STATUS_REG` |
| `configure_accel` | `full_scale: int=0, odr: int=4, low_power: bool=False` | — | `CTRL1_XL` FS: 0 = ±2, 1 = ±4, 2 = ±8, 3 = ±16 *g* (the driver maps to the register coding); `odr` code 0–11 (0 = power-down, 11 = 1.6 Hz and implies low power); `low_power` sets `CTRL6_C.XL_HM_MODE` (low power / normal for codes ≤ 5); other `CTRL1_XL` bits preserved; updates the cached sensitivity |
| `configure_gyro` | `full_scale: int=1, odr: int=4, low_power: bool=False` | — | `CTRL2_G` FS: 0 = ±125, 1 = ±250, 2 = ±500, 3 = ±1000, 4 = ±2000 dps (driver sets `FS_125` for 0); `odr` code 0–10; `low_power` sets `CTRL7_G.G_HM_MODE`; updates the cached sensitivity |
| `configure_accel_filters` | `lpf1_odr_div4: bool=False, analog_bw_400hz: bool=False, lpf2: bool=False, cutoff: int=0, high_pass: bool=False, low_noise: bool=False` | — | `CTRL1_XL.LPF1_BW_SEL` / `BW0_XL`, `CTRL8_XL` `LPF2_XL_EN`, `HPCF_XL`, `HP_SLOPE_XL_EN`, `INPUT_COMPOSITE`; also sets `CTRL10_C.FUNC_EN` when `lpf2` or `high_pass` is requested (the datasheet ties the filters to `FUNC_EN`) |
| `configure_gyro_filters` | `lpf1: bool=False, bandwidth: int=0, high_pass: bool=False, hp_cutoff: int=0` | — | `CTRL4_C.LPF1_SEL_G`, `CTRL6_C.FTYPE`, `CTRL7_G` `HP_EN_G` / `HPM_G` (high pass only in high-performance mode) |
| `set_gyro_sleep` | `enabled: bool` | — | `CTRL4_C.SLEEP` |
| `timestamp` | — | `int` | 24-bit counter from `0x40`–`0x42` (needs `enable_timestamp`) |
| `enable_timestamp` | `enabled: bool=True, high_resolution: bool=False` | — | `CTRL10_C.TIMER_EN` and `WAKE_UP_DUR.TIMER_HR` (0 = 6.4 ms, 1 = 25 µs per LSB) |
| `reset_timestamp` | — | — | Writes `0xAA` to `TIMESTAMP2_REG` |
| `set_accel_offset` | `x: float, y: float, z: float` | — | `X/Y/Z_OFS_USR`, m/s²; selects the fine weight (2⁻¹⁰ *g*, ±0.124 *g*) when every value fits, otherwise the coarse weight (2⁻⁶ *g*, ±1.98 *g*) via `CTRL6_C.USR_OFF_W`; volatile |
| `configure_fifo` | `mode: int=6, odr: int=4, gyro_decimation: int=1, accel_decimation: int=1, watermark: int=0, stop_on_threshold: bool=False, temperature: bool=False` | — | `FIFO_CTRL1`–`FIFO_CTRL5`: mode code (0 bypass, 1 FIFO, 3 continuous-to-FIFO, 4 bypass-to-continuous, 6 continuous), FIFO ODR code (≤ both sensor ODRs), decimation codes 0–7, watermark in words (0–2047, 0 = off), temperature as 4th data set; writes bypass first so the FIFO is emptied |
| `fifo_status` | — | `int` | Raw `FIFO_STATUS2` byte (watermark, overrun, smart-full, empty flags) |
| `fifo_count` | — | `int` | Unread words (`DIFF_FIFO[10:0]`) |
| `fifo_pattern` | — | `int` | 10-bit `FIFO_PATTERN`: index of the word the next read returns |
| `read_fifo` | `words: int=None` | `bytes` | Reads up to `words` 16-bit words (default: all unread) from `FIFO_DATA_OUT_L` in chunks of at most 32 bytes; little-endian words; data sets are in this order per sample: gyroscope X, Y, Z, accelerometer X, Y, Z, (temperature / step-timestamp 4th set), see Implementation Notes |
| `reset_fifo` | — | — | Bypass mode, then the previous mode again (the first sample after a mode switch must be discarded by the caller) |
| `configure_wake_up` | `threshold_g: float=0.5, duration: int=0, slope_filter: bool=True` | — | `WAKE_UP_THS.WK_THS`, `WAKE_UP_DUR.WAKE_DUR` (0–3 ODR periods), `TAP_CFG.SLOPE_FDS`; threshold resolution FS_XL/64 |
| `configure_free_fall` | `threshold_mg: int=312, duration: int=3` | — | `FREE_FALL.FF_THS` (nearest of 156 / 219 / 250 / 312 / 344 / 406 / 469 / 500 mg), 6-bit duration in ODR periods in `FF_DUR` |
| `configure_tap` | `threshold_g: float=1.0, axes: int=0b111, shock: int=2, quiet: int=2, duration: int=3, double_tap: bool=True` | — | `TAP_THS_6D.TAP_THS` (resolution FS_XL/32), `TAP_CFG` axis enables (bit 0 X, 1 Y, 2 Z), `INT_DUR2` (`shock` / `quiet` / `duration` as register codes 0–3 / 0–3 / 0–15), `WAKE_UP_THS.SINGLE_DOUBLE_TAP`; use an accelerometer ODR ≥ 416 Hz for useful tap timing |
| `tap_status` | — | `(int, int, bool)` | `(count, axes, negative)` from `TAP_SRC`: count 0 / 1 / 2, axis mask bit 0 X / 1 Y / 2 Z, sign (reading clears latched flags) |
| `configure_orientation` | `threshold_deg: int=80, four_d: bool=False` | — | `TAP_THS_6D.SIXD_THS` (80 / 70 / 60 / 50°), `D4D_EN` |
| `orientation` | — | `int` | Raw `D6D_SRC` byte `ZH ZL YH YL XH XL` (bits 5:0, plus `D6D_IA` bit 6) |
| `configure_inactivity` | `mode: int=1, sleep_duration: int=1` | — | `TAP_CFG.INACT_EN` (0 off, 1 accelerometer to 12.5 Hz, 2 + gyroscope sleep, 3 + gyroscope power-down), `WAKE_UP_DUR.SLEEP_DUR` |
| `enable_basic_interrupts` | `enabled: bool=True` | — | `TAP_CFG.INTERRUPTS_ENABLE`; also done by `enable_interrupt` for the event sources |
| `configure_pedometer` | `threshold: int=16, use_4g: bool=False, debounce_time: int=13, debounce_steps: int=6` | — | Bank A `CONFIG_PEDO_THS_MIN` (`ths_min` 0–31, `PEDO_FS`), `PEDO_DEB_REG` (`DEB_TIME` × 80 ms, `DEB_STEP`); performed in power-down (previous ODRs restored) |
| `enable_pedometer` | `enabled: bool=True` | — | `CTRL10_C.FUNC_EN` and `PEDO_EN`; `FUNC_EN` stays set while any embedded function is enabled |
| `step_count` | — | `int` | 16-bit count from `STEP_COUNTER_L/H` |
| `reset_step_count` | — | — | Pulses `CTRL10_C.PEDO_RST_STEP` |
| `enable_tilt` | `enabled: bool=True` | — | `CTRL10_C.TILT_EN` with `FUNC_EN` |
| `configure_significant_motion` | `threshold: int=6` | — | Bank A `SM_THS` (8 bits); performed in power-down |
| `enable_significant_motion` | `enabled: bool=True` | — | `CTRL10_C.SIGN_MOTION_EN` with `FUNC_EN`; the datasheet states no units for `SM_THS` |
| `self_test_accel` | — | `(bool, (float, float, float))` | Accelerometer self-test; returns `(passed, (x, y, z) output change in m/s²)`; passes when every axis changes by 90–1700 mg |
| `self_test_gyro` | — | `(bool, (float, float, float))` | Gyroscope self-test; returns `(passed, (x, y, z) output change in rad/s)`; passes when every axis changes by 150–700 dps (±2000 dps range) |
| `reset` | — | — | Soft reset (`CTRL3_C.SW_RESET`) and wait 35 ms; run `init` again afterwards |
| `enable_interrupt` / `disable_interrupt` / `on_interrupt` / `off_interrupt` / `poll_interrupt` / `configure_interrupt_pins` | see Interrupt | | |

**Additional configuration options:**
- Accelerometer ±2 / ±4 / ±8 / ±16 *g*, gyroscope ±125 / ±250 / ±500 / ±1000 / ±2000 dps
- ODR 12.5 Hz … 6.66 kHz independent per sensor, accelerometer 1.6 Hz low power; high-performance / normal / low-power modes
- Accelerometer LPF1 / LPF2 / high-pass / slope filters, gyroscope LPF1 and high-pass filter
- Accelerometer user offset correction (per-axis, two weights)
- 4 kB FIFO (bypass, FIFO, continuous, continuous-to-FIFO, bypass-to-continuous) with decimation and watermark
- Wake-up, free-fall, single/double tap, 4D/6D orientation, activity/inactivity, tilt, significant motion, step detector and step counter
- Timestamp counter (6.4 ms or 25 µs resolution)
- Interrupt routing to INT1 / INT2, polarity, push-pull / open-drain, latched or pulsed
- Accelerometer and gyroscope self-test

## Data Conversion

```
accel_raw    = int16(OUTX_H_XL << 8 | OUTX_L_XL)                 # low byte first (BLE = 0)
acceleration = accel_raw * sensitivity_mg / 1000 * 9.80665       # m/s^2
    # sensitivity (mg/LSB): 0.061 (±2 g), 0.122 (±4 g), 0.244 (±8 g), 0.488 (±16 g)

gyro_raw     = int16(OUTX_H_G << 8 | OUTX_L_G)
angular_rate = gyro_raw * sensitivity_mdps / 1000 * pi / 180     # rad/s
    # sensitivity (mdps/LSB): 4.375 (±125), 8.75 (±250), 17.5 (±500), 35 (±1000), 70 (±2000)

temp_raw     = int16(OUT_TEMP_H << 8 | OUT_TEMP_L)
temperature  = 25.0 + temp_raw / 256.0                           # °C   (0 LSB at 25 °C typical, offset ±15 °C)

timestamp    = TIMESTAMP2 << 16 | TIMESTAMP1 << 8 | TIMESTAMP0   # LSB = 6.4 ms (TIMER_HR = 0) or 25 µs (TIMER_HR = 1); wraps at 0xFFFFFF
fifo_words   = (FIFO_STATUS2 & 0x07) << 8 | FIFO_STATUS1
fifo_pattern = (FIFO_STATUS4 & 0x03) << 8 | FIFO_STATUS3
step_count   = STEP_COUNTER_H << 8 | STEP_COUNTER_L              # 16-bit, wraps at 65536
```

Parameter encodings:

```
FS_XL register code          = {0: 0b00 (±2 g), 1: 0b10 (±4 g), 2: 0b11 (±8 g), 3: 0b01 (±16 g)}
tap threshold code           = round(threshold_g / (FS_XL_g / 32))       # 5 bit, 0..31
wake-up threshold code       = round(threshold_g / (FS_XL_g / 64))       # 6 bit, 0..63
accel offset code            = round(offset_m_s2 / 9.80665 * 1024)       # signed 8 bit, fine weight (|code| <= 127)
                             = round(offset_m_s2 / 9.80665 * 64)         # coarse weight (USR_OFF_W = 1)
free-fall duration           = FF_DUR5 << 5 | FF_DUR[4:0]                # ODR periods
pedometer debounce time      = DEB_TIME * 80 ms
accel self-test change       = |OUT(selftest on) - OUT(selftest off)| * 0.061 mg  # at ±2 g
gyro self-test change        = |OUT(selftest on) - OUT(selftest off)| * 70 mdps   # at ±2000 dps
```

## Node-RED

Node name: `periph-lsm6dsl`  
Package: `node-red-contrib-periph-imu`

| Input trigger | Output `msg.payload` fields | Notes |
|---------------|-----------------------------|-------|
| any message | `{ accel: { x, y, z }, gyro: { x, y, z }, temperature: float }` | Acceleration in m/s², angular rate in rad/s, temperature in °C |

Config panel fields:
- **Transport** — I²C or SPI
- **Bus** — I²C bus number or SPI bus/device
- **I²C address** — `0x6A` (SA0 = GND) or `0x6B` (SA0 = VDD_IO)
- **Accelerometer range** — ±2 / ±4 / ±8 / ±16 *g*
- **Gyroscope range** — ±125 / ±250 / ±500 / ±1000 / ±2000 dps
- **Output data rate** — 12.5 / 26 / 52 / 104 / 208 / 416 / 833 / 1660 Hz (codes 1…8, applied to both sensors)

### Demo flow

An inject node triggers every 100 ms into `periph-lsm6dsl`; a function node computes roll and pitch from the acceleration and integrates the gyro rate into a complementary-filter tilt estimate; a debug node shows the values. Demonstrates 6-DOF tilt estimation.

## Examples

### Demo

Motion monitor with step counting, tap, free-fall and orientation detection. Initialise the Full driver, run `self_test_accel()` and `self_test_gyro()` and print pass/fail (keep the board still), then re-`init`. Configure ±4 *g* / ±500 dps at 416 Hz (`odr` 6) with `configure_accel` and `configure_gyro`, and enable the gyroscope LPF1 (bandwidth code 1) with `configure_gyro_filters`. Configure the pedometer with `configure_pedometer` and `enable_pedometer`, taps with `configure_tap`, free fall with `configure_free_fall`, orientation with `configure_orientation`, and enable the timestamp with `enable_timestamp`. Every 100 ms use `data_ready()` to gate `read_all()` and print roll and pitch (from the acceleration), the gyro magnitude in rad/s, the die temperature and `step_count()`; read `poll_interrupt()` and print "TAP single/double on axis X/Y/Z" (from `tap_status()`), "FREE FALL", and the new orientation (from `orientation()`) when the corresponding bit is set. Enable the FIFO in continuous mode with watermark 60 words, and once per second drain it with `read_fifo()` and print the word count, the `fifo_pattern()` before the drain and the number of 6-word gyroscope+accelerometer sets. Run 60 s and exit. Exercises `init`, `self_test_accel`, `self_test_gyro`, `configure_accel`, `configure_gyro`, `configure_gyro_filters`, `configure_pedometer`, `enable_pedometer`, `step_count`, `configure_tap`, `tap_status`, `configure_free_fall`, `configure_orientation`, `orientation`, `enable_timestamp`, `timestamp`, `poll_interrupt`, `read_all`, `data_ready`, `temperature`, `configure_fifo`, `fifo_count`, `fifo_pattern`, `read_fifo`.

## Timing Constraints

- **Power-on to register access:** 35 ms (turn-on time, datasheet Table 4, typical). The datasheet defines no explicit soft-reset recovery time; the driver waits the same 35 ms after `SW_RESET` clears. **Conformance-checked** as `reset_recovery` (min 35 ms): from the `CTRL3_C` write that sets `SW_RESET` to the next transaction, against the sigrok decoder's `reset_recovery_start` / `reset_recovery_done` annotation pair — see [Sigrok Decoder](#sigrok-decoder) and `specs/imu/lsm6dsl_timing.conf`. The 35 ms bound is the datasheet's power-on figure applied to the soft reset (driver-chosen, not datasheet-stated for `SW_RESET`).
- **Temperature sensor:** 52 Hz refresh (or the accelerometer ODR when the accelerometer is in low-power mode and the gyroscope is off); 500 µs stabilisation after power-on.
- **Sensor start-up / settling:** not specified in this datasheet revision; the driver waits 80 ms after `init` and after enabling a sensor from power-down before the first read, and discards the first sample after an ODR, full-scale or filter change. Not conformance-checked.
- **High-pass reference mode:** the first output sample after enabling must be discarded.
- **FIFO mode switches:** the first sample acquired when switching into or out of a FIFO mode must be discarded.
- **Embedded-function register writes:** the device must be in power-down (both ODRs 0) while bank A is accessed; the driver powers both sensors down, writes, and restores the ODRs.
- **SPI:** 10 MHz max (100 ns clock cycle), CS setup 5 ns, hold 20 ns, SDO valid ≤ 50 ns; I²C 400 kHz.
- **Data-ready pulse:** 75 µs when `DRDY_PULSED` = 1.

## Implementation Notes

- **Register-addressed:** accept `RegisterConnection` (1-byte register address) and call `connection.read(reg, length)` / `connection.write(reg, data)` directly — no chip-local `_read_reg`/`_write_reg` and no `bus_type` branch (see `specs/feature_register_access_design.md`). The SPI connection is built with `read_bit=0x80` and no multi-byte bit.
- **`IF_INC` and `BDU`:** `IF_INC` resets to 1 so bursts work from power-up; `BDU` resets to 0 and `init` sets it so a 16-bit value is never torn across an update (the datasheet recommends it for FIFO and status reads too). With `BDU` = 1 the output registers update only after both bytes were read — always read the pair, which a burst does.
- **Shadow registers:** `CTRL1_XL`, `CTRL2_G`, `CTRL3_C`, `CTRL4_C`, `CTRL6_C`, `CTRL7_G`, `CTRL8_XL`, `CTRL10_C`, `TAP_CFG`, `WAKE_UP_THS`, `WAKE_UP_DUR`, `INT1_CTRL`, `INT2_CTRL`, `MD1_CFG` and `MD2_CFG` hold fields owned by different features; the driver caches the last written value of each and modifies only its own bits. `CTRL3_C` keeps `BDU` and `IF_INC` set at all times.
- **Accelerometer full-scale coding:** the register order is ±2 / ±16 / ±4 / ±8 *g* (codes 0–3). The driver exposes a monotonic index (0–3 = ±2 / ±4 / ±8 / ±16 *g*) and translates. The sensitivity cache is updated by `configure_accel`, so samples read right after a change use the new scale.
- **Power-down is ODR = 0:** each sensor is powered up from power-down by writing a non-zero `ODR_XL` / `ODR_G`. Both can be off at the same time (needed for the bank-A writes).
- **Bank-A access:** write `FUNC_CFG_ACCESS` ← `0x80`, write the bank-A register(s), write `FUNC_CFG_ACCESS` ← `0x00`. Writing any other bit of `FUNC_CFG_ACCESS` (notably `FUNC_CFG_EN_B`) is forbidden. The driver restores the previous ODRs afterwards (paying the start-up wait again).
- **Embedded functions:** `FUNC_EN` (`CTRL10_C` bit 2) is shared by pedometer, tilt, significant motion and the accelerometer LPF2 / high-pass filters; the driver tracks which of them requested it and clears the bit only when none remain. The pedometer is only functional with the accelerometer on; the datasheet gives no minimum ODR for it.
- **Step counter reset:** `PEDO_RST_STEP` (`CTRL10_C` bit 1) is set and must be cleared by the host; `reset_step_count` pulses it with two writes.
- **FIFO word order and data sets:** the FIFO holds four 6-byte data sets in a recurring pattern: set 1 gyroscope, set 2 accelerometer, set 3 external sensor (not used), set 4 temperature or step-counter + timestamp (or external sensor 7–12). Only enabled sets (decimation ≠ 0) appear. With gyroscope and accelerometer at decimation 1 and set 4 off, a sample is 6 words: gyro X, Y, Z, accel X, Y, Z. With decimation the sets appear at lower rates and `fifo_pattern()` identifies the position of the next word (pattern counts words within the repeating cycle). `read_fifo` returns the words as read and leaves their interpretation to the caller; for the common gyro + accelerometer, no-decimation case the examples unpack 6-word groups.
- **FIFO size is stated inconsistently:** §5.5 says "4 kbytes" and, in §5.5.2, "up to 4096 samples of 16 bits each", while the threshold and count fields are 11 bits (0–2047 words). The driver uses 11-bit values and does not assume the capacity; 4 kB = 2048 words is the consistent reading. **Verify on hardware.**
- **FIFO read:** read `FIFO_STATUS1`/`2` (the count), then burst-read `FIFO_DATA_OUT_L` (`0x3E`). The datasheet shows `FIFO_DATA_OUT_L`/`H` as the output window but does not state what a burst longer than two bytes returns with `IF_INC` = 1 (reading past `0x3F` would walk into `TIMESTAMP0_REG`). The driver reads one word (2 bytes) per transaction from `0x3E`, which is correct under every reading; a longer burst relying on an address wrap from `0x3F` back to `0x3E` is a performance optimisation to be verified on hardware before use.
- **Sleep / inactivity:** `INACT_EN` forces the accelerometer to 12.5 Hz low power (and optionally the gyroscope to sleep / power-down) after the inactivity period and restores the configured ODRs on activity; the cached ODRs are not changed by the chip's switch, so after an inactivity event `configure_accel` is the way to read back the configured state.
- **Offsets:** the datasheet says the `X_OFS_USR` / `Y_OFS_USR` value is added and the `Z_OFS_USR` value is subtracted; the sign conventions of the physical result are not otherwise stated. The driver writes the offset to be *added* to each axis and negates Z, so the caller's offsets compensate the readings the same way on all three axes. The weight bit is `CTRL6_C` bit 3 (`USR_OFF_W` in the register table); footnote text cites "CTRL6_C(4)", an off-by-one in the datasheet. **Verify the Z sign on hardware.**
- **Self-test procedure:** the datasheet gives only the pass limits (Table 3) and the `ST_XL` / `ST_G` encodings, not a step sequence. The driver defines it: save the configuration; accelerometer: ±2 *g*, 52 Hz, power up, wait 100 ms, discard one sample, average 5 samples (self-test off); write `CTRL5_C.ST_XL` = 01 (positive), wait 100 ms, discard one sample, average 5; restore. Gyroscope: ±2000 dps, 208 Hz, same pattern with `ST_G` = 01. The change per axis is compared with the limits above (the accelerometer limits are full-scale independent; the gyroscope limits are given for 250 and 2000 dps). **The sequence and timings are driver-defined; verify on hardware.**
- **Reserved bits:** every register write keeps reserved bits at 0; read-modify-write is not used (the shadow registers carry the value), so reserved bits never get a stale 1.
- **Inconsistencies in the datasheet:** `CTRL9_XL` reset (`0x00` in Table 19, "default 1" in the `DEN_X/Y/Z` text); `FF_DUR5` / `FF_DUR[4:0]` span two registers; `FS_XL` register coding is non-monotonic; the LSb weights "FS_XL/25" and "FS_XL/26" lost their exponents in the text layer.
- **Siblings:** other ST modules in the same family use compatible register maps but not an identical one; this spec covers only the LSM6DSL datasheet (document DocID028475 Rev 7). `WHO_AM_I` = `0x6A` is the only identity check; a compatible-looking part may report the same value, in which case the datasheet gives no way to tell them apart.
- **Not covered:** the I²C master / sensor hub, external-sensor FIFO data sets and `SENSORHUB*_REG`, soft-iron / hard-iron correction, sensor synchronisation, DEN, wrist tilt, step-count-delta interrupt, `ROUNDING` burst reads, 3-wire SPI as a driver option, level/edge trigger modes (`CTRL6_C` DEN bits), memory reboot (`BOOT`), 8-bit-only FIFO storage.
- **Datasheet revision:** the committed datasheet is DocID028475 Rev 7, 114 pages, supplied as an attachment to the issue (#881).

## Sigrok Decoder

Decoder id `lsm6dsl`, input `['i2c', 'spi']`. Matches I²C addresses `0x6A` and `0x6B` and any SPI chip-select channel. For SPI the read bit (`0x80`) is stripped from the first byte and the register is named from the remaining address. The decoder annotates every register of the register map by name; decodes `CTRL1_XL` / `CTRL2_G` (ODR in Hz, full scale in *g* / dps), `CTRL3_C`, `CTRL4_C`, `CTRL5_C`, `CTRL6_C`, `CTRL7_G`, `CTRL8_XL`, `CTRL10_C`, `FIFO_CTRL1`–`FIFO_CTRL5`, `INT1_CTRL`, `INT2_CTRL`, `MD1_CFG`, `MD2_CFG`, `TAP_CFG`, `TAP_THS_6D`, `INT_DUR2`, `WAKE_UP_THS`, `WAKE_UP_DUR`, `FREE_FALL`, `STATUS_REG`, `FIFO_STATUS2`, `WAKE_UP_SRC`, `TAP_SRC`, `D6D_SRC` and `FUNC_SRC1` into named flags; assembles burst reads of `0x20`–`0x2D` as temperature (°C), angular rate (rad/s) and acceleration (m/s²) at the last-seen full scales; assembles reads of `0x40`–`0x42` as the timestamp and `0x4B`–`0x4C` as the step count; shows `WHO_AM_I` reads checked against `0x6A`; tracks `FUNC_CFG_ACCESS` and names bank-A register accesses (`CONFIG_PEDO_THS_MIN`, `SM_THS`, `PEDO_DEB_REG`) while the bank is open; flags a multi-byte read at `IF_INC` = 0 as a warning and any write of a non-zero `FUNC_CFG_ACCESS` other than `0x80` / `0x00` as a warning. For the conformance check the decoder emits, in the `timing` annotation row shaped per `specs/sigrok_annotations.md`'s Variable-Length Annotation Convention: `reset_recovery_start` on a `CTRL3_C` write with bit 0 set and `reset_recovery_done` on the next transaction (the `reset_recovery` check). The check's bounds are in `specs/imu/lsm6dsl_timing.conf`.

## Implementation Checklist

Tick each box as the item is committed. The PR may not be opened until every box is ticked.

### Python
- [x] Driver `python/periph/chips/imu/lsm6dsl.py` — Google-style docstring on every class and public method
- [x] Examples `python/examples/imu/lsm6dsl/minimal.py` — Tier-1 signature comment on every call
- [x] Examples `python/examples/imu/lsm6dsl/complete.py` — Tier-1 + Tier-2
- [x] Examples `python/examples/imu/lsm6dsl/demo.py` — Tier-1 + Tier-3
- [x] Tests `python/tests/imu/lsm6dsl_test.py` (MicroPython)
- [x] Tests `python/tests/imu/lsm6dsl_test_cp.py` (CircuitPython)
- [x] Tests `python/tests/imu/lsm6dsl_test_linux.py` (Linux)
- [x] Unit test `python/tests/imu/lsm6dsl_test_unit.py` — mocked via `python/periph/connection/i2c_mock.py`, run via `test_linux.sh` (see `specs/testing_framework.md`)

### UIFlow 1
- [x] Manifest `python/uiflow1/imu/lsm6dsl/lsm6dsl.json` — `Periph` category, `#C084FC` color
- [x] Blocks `python/uiflow1/imu/lsm6dsl/lsm6dsl_*.py` — one execute block for `init`, one value/execute block per other `Full`-class method wrapped
- [x] Generated `python/uiflow1/imu/lsm6dsl/lsm6dsl.m5b` — run `python/uiflow1/generate.sh`, commit the output

### UIFlow 2
- [x] Wrapper class `python/uiflow2/imu/lsm6dsl/LSM6DSL.py` — YAML docstrings per `python/uiflow2/UIFLOW2_BLOCKS.md`, `Periph` category, `#C084FC` color; one method for `init`, one method per other `Full`-class method wrapped, with a return annotation only on methods that return a value
- [x] Exported `python/uiflow2/imu/lsm6dsl/LSM6DSL.m5b2` — built by hand in the UiFlow 2 web IDE's Block Designer (no generator — see `python/uiflow2/UIFLOW2_BLOCKS.md` § Workflow), commit the output alongside the wrapper class

### C++
- [ ] Driver `cpp/src/chips/imu/LSM6DSL.h` — Doxygen `/** @brief */` on every class and public method
- [ ] Driver `cpp/src/chips/imu/LSM6DSL.cpp`
- [ ] Examples `cpp/examples/arduino/imu/LSM6DSL/minimal/minimal.ino` — Tier-1
- [ ] Examples `cpp/examples/arduino/imu/LSM6DSL/complete/complete.ino` — Tier-1 + Tier-2
- [ ] Examples `cpp/examples/arduino/imu/LSM6DSL/demo/demo.ino` — Tier-1 + Tier-3
- [ ] Arduino sketches use `#include <Periph.h>`; `cpp/src/Periph.h` regenerated (`node cpp/scripts/generate-periph-header.js`); `cpp/test_arduino_examples.sh` passes for `esp32:esp32:esp32s3` and `arduino:avr:mega` (see AGENTS.md)
- [ ] Examples `cpp/examples/linux/imu/LSM6DSL/minimal/main.cpp` — Tier-1
- [ ] Examples `cpp/examples/linux/imu/LSM6DSL/complete/main.cpp` — Tier-1 + Tier-2
- [ ] Examples `cpp/examples/linux/imu/LSM6DSL/demo/main.cpp` — Tier-1 + Tier-3
- [ ] Examples `cpp/examples/zephyr/imu/LSM6DSL/minimal/main.cpp` — Tier-1
- [ ] Examples `cpp/examples/zephyr/imu/LSM6DSL/complete/main.cpp` — Tier-1 + Tier-2
- [ ] Examples `cpp/examples/zephyr/imu/LSM6DSL/demo/main.cpp` — Tier-1 + Tier-3
- [ ] Examples `cpp/examples/espidf/imu/LSM6DSL/minimal/main/main.cpp` — Tier-1
- [ ] Examples `cpp/examples/espidf/imu/LSM6DSL/complete/main/main.cpp` — Tier-1 + Tier-2
- [ ] Examples `cpp/examples/espidf/imu/LSM6DSL/demo/main/main.cpp` — Tier-1 + Tier-3
- [ ] Examples `cpp/examples/picosdk/imu/LSM6DSL/minimal/src/main.cpp` — Tier-1
- [ ] Examples `cpp/examples/picosdk/imu/LSM6DSL/complete/src/main.cpp` — Tier-1 + Tier-2
- [ ] Examples `cpp/examples/picosdk/imu/LSM6DSL/demo/src/main.cpp` — Tier-1 + Tier-3
- [ ] Examples `cpp/examples/stm32cube/imu/LSM6DSL/minimal/Core/Src/main.cpp` — Tier-1
- [ ] Examples `cpp/examples/stm32cube/imu/LSM6DSL/complete/Core/Src/main.cpp` — Tier-1 + Tier-2
- [ ] Examples `cpp/examples/stm32cube/imu/LSM6DSL/demo/Core/Src/main.cpp` — Tier-1 + Tier-3
- [ ] Tests `cpp/tests/imu/lsm6dsl_test/lsm6dsl_test.ino` (Arduino)
- [ ] Tests `cpp/tests/imu/lsm6dsl_test_linux/lsm6dsl_test_linux.cpp` (Linux GCC)
- [ ] Tests `cpp/tests/imu/lsm6dsl_test_zephyr/src/main.cpp` (Zephyr)
- [ ] Tests `cpp/tests/imu/lsm6dsl_test_espidf/main/main.cpp` (ESP-IDF)
- [ ] Tests `cpp/tests/imu/lsm6dsl_test_picosdk/src/main.cpp` (Pico SDK)
- [ ] Tests `cpp/tests/imu/lsm6dsl_test_stm32cube/Core/Src/main.cpp` (STM32Cube)
- [ ] Unit test `cpp/tests/imu/lsm6dsl_test_unit/lsm6dsl_test_unit.cpp` — mocked via `cpp/src/connection/I2CConnectionMock.h/.cpp`, run via `test_linux.sh` (see `specs/testing_framework.md`)

### Node.js
- [ ] Driver `nodejs/packages/periph/src/chips/imu/lsm6dsl.js` — JSDoc on every class and exported method
- [ ] Examples `nodejs/packages/periph/examples/imu/lsm6dsl/minimal.js` — Tier-1
- [ ] Examples `nodejs/packages/periph/examples/imu/lsm6dsl/complete.js` — Tier-1 + Tier-2
- [ ] Examples `nodejs/packages/periph/examples/imu/lsm6dsl/demo.js` — Tier-1 + Tier-3
- [ ] Tests `nodejs/tests/imu/lsm6dsl_test.js`
- [ ] Unit test `nodejs/tests/imu/lsm6dsl_test_unit.js` — mocked via `nodejs/packages/periph/src/connection/i2c_mock.js`, run via `test_linux.sh` (see `specs/testing_framework.md`)

### Node-RED
- [ ] Node runtime `nodejs/packages/node-red-contrib-periph-imu/nodes/lsm6dsl/lsm6dsl.js`
- [ ] Node editor `nodejs/packages/node-red-contrib-periph-imu/nodes/lsm6dsl/lsm6dsl.html` — `data-help-name` section with inputs, outputs, and config description
- [ ] Demo flow `nodejs/packages/node-red-contrib-periph-imu/examples/lsm6dsl/demo.json` — tab `info` field describes the scenario

### Rust
- [ ] Driver `rust/periph/src/chips/imu/lsm6dsl.rs` — `//!` module doc + `///` on every `pub` item
- [ ] Examples `rust/examples/linux/imu/lsm6dsl/minimal/src/main.rs` — Tier-1
- [ ] Examples `rust/examples/linux/imu/lsm6dsl/complete/src/main.rs` — Tier-1 + Tier-2
- [ ] Examples `rust/examples/linux/imu/lsm6dsl/demo/src/main.rs` — Tier-1 + Tier-3
- [ ] Tests `rust/tests/imu/lsm6dsl_test/src/main.rs` (Linux)
- [ ] Tests `rust/tests/imu/lsm6dsl_test_esp32s3/src/main.rs` (ESP32-S3)
- [ ] Unit tests `#[cfg(test)] mod tests` colocated in `rust/periph/src/chips/imu/lsm6dsl.rs` — `embedded-hal-mock`, run via `cargo test -p periph --features std`, wrapped by `test_linux.sh` (see `specs/testing_framework.md`)

### Go
- [ ] Driver `go/periph/chips/imu/lsm6dsl.go` — Go doc comment on every exported type and method
- [ ] Examples `go/examples/linux/imu/lsm6dsl/minimal/minimal.go` — Tier-1 signature comment on every call
- [ ] Examples `go/examples/linux/imu/lsm6dsl/complete/complete.go` — Tier-1 + Tier-2
- [ ] Examples `go/examples/linux/imu/lsm6dsl/demo/demo.go` — Tier-1 + Tier-3
- [ ] Examples `go/examples/tinygo/imu/lsm6dsl/minimal/minimal.go` — Tier-1 (TinyGo)
- [ ] Examples `go/examples/tinygo/imu/lsm6dsl/complete/complete.go` — Tier-1 + Tier-2 (TinyGo)
- [ ] Examples `go/examples/tinygo/imu/lsm6dsl/demo/demo.go` — Tier-1 + Tier-3 (TinyGo)
- [ ] Tests `go/tests/imu/lsm6dsl_test/main.go` — PASS/FAIL/===DONE=== protocol (host)
- [ ] Tests `go/tests/imu/lsm6dsl_test_tinygo/main.go` — PASS/FAIL/===DONE=== protocol (TinyGo)
- [ ] Unit test `go/periph/chips/imu/lsm6dsl_test.go` — struct literal implementing `Connection`, run via `go test ./periph/chips/...`, wrapped by `test_linux.sh` (see `specs/testing_framework.md`)

### JVM
- [ ] Driver `jvm/periph-java/src/main/java/it/uhde/periph/chips/imu/LSM6DSLMinimal.java` — Javadoc on every class and public method
- [ ] Driver `jvm/periph-java/src/main/java/it/uhde/periph/chips/imu/LSM6DSLFull.java` — Javadoc on every class and public method
- [ ] Driver `jvm/periph-kotlin/src/main/kotlin/it/uhde/periph/chips/imu/LSM6DSLMinimal.kt` — KDoc on every class and public method
- [ ] Driver `jvm/periph-kotlin/src/main/kotlin/it/uhde/periph/chips/imu/LSM6DSLFull.kt` — KDoc on every class and public method
- [ ] Driver `jvm/periph-groovy/src/main/groovy/it/uhde/periph/chips/imu/LSM6DSLMinimal.groovy` — Groovydoc on every class and public method
- [ ] Driver `jvm/periph-groovy/src/main/groovy/it/uhde/periph/chips/imu/LSM6DSLFull.groovy` — Groovydoc on every class and public method
- [ ] Examples `jvm/examples/java/imu/lsm6dsl/Minimal.java` — Tier-1
- [ ] Examples `jvm/examples/java/imu/lsm6dsl/Complete.java` — Tier-1 + Tier-2
- [ ] Examples `jvm/examples/java/imu/lsm6dsl/Demo.java` — Tier-1 + Tier-3
- [ ] Examples `jvm/examples/kotlin/imu/lsm6dsl/Minimal.kt` — Tier-1
- [ ] Examples `jvm/examples/kotlin/imu/lsm6dsl/Complete.kt` — Tier-1 + Tier-2
- [ ] Examples `jvm/examples/kotlin/imu/lsm6dsl/Demo.kt` — Tier-1 + Tier-3
- [ ] Examples `jvm/examples/groovy/imu/lsm6dsl/Minimal.groovy` — Tier-1
- [ ] Examples `jvm/examples/groovy/imu/lsm6dsl/Complete.groovy` — Tier-1 + Tier-2
- [ ] Examples `jvm/examples/groovy/imu/lsm6dsl/Demo.groovy` — Tier-1 + Tier-3
- [ ] Tests `jvm/tests/imu/lsm6dsl/LSM6DSLTest.java` (Pi hardware, JBang)
- [ ] Unit test `jvm/periph-java/src/test/java/it/uhde/periph/chips/imu/LSM6DSLTest.java` (JUnit)
- [ ] Unit test `jvm/periph-kotlin/src/test/kotlin/it/uhde/periph/chips/imu/LSM6DSLTest.kt` (Kotest/JUnit5)
- [ ] Unit test `jvm/periph-groovy/src/test/groovy/it/uhde/periph/chips/imu/LSM6DSLSpec.groovy` (Spock) — all three reuse `MockConnection` from `periph-connection`'s test scope, run via `mvn test` per module, wrapped by `test_linux_<lang>.sh` (see `specs/testing_framework.md`)

### Sigrok
- [ ] Decoder `sigrok/lsm6dsl/__init__.py` — module docstring describing transport input, addresses, and what is annotated
- [ ] Decoder `sigrok/lsm6dsl/pd.py` — for every Timing Constraint above with a conformance check, emits the named start/end annotation pair the Sigrok Decoder section names

### Conformance
- [ ] Checker `conformance/imu/lsm6dsl_conformance.py` — one per chip (not per language); see `specs/testing_framework.md`, "Conformance Implementation"
- [ ] Timing config `specs/imu/lsm6dsl_timing.conf` — machine-readable mirror of this spec's Timing Constraints section, one entry per conformance-checked constraint
- [ ] Decoder `sigrok/lsm6dsl/pd.py` — annotates all named registers / fields; produces `OUTPUT_ANN` and `OUTPUT_PYTHON` (see `specs/sigrok_annotations.md`)
