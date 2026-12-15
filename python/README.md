# periph

Peripheral chip drivers for MicroPython, CircuitPython, and Linux

- **Three targets** — MicroPython, CircuitPython, and Linux (`/dev/i2c-N` via `smbus2`)
- **Same driver code everywhere** — only the connection class changes per platform
- **Two-tier API** — `*Minimal` for the primary use case, `*Full` for complete chip functionality

## Install

```sh
pip install periph[linux]   # Linux host: also installs smbus2, spidev, gpiod, pyserial
```

On MicroPython, install with `mip`: the whole library, one category, or a single chip, each with the connection files it needs:

```sh
mpremote mip install github:tuhde/Periph/python/periph
mpremote mip install github:tuhde/Periph/python/periph/chips/power
mpremote mip install github:tuhde/Periph/python/periph/chips/power/ina226.json
```

Append `@vX.Y.Z` to pin a release. On CircuitPython, copy the `periph/` package onto the device's filesystem instead.

## Example

```python
from periph.connection.i2c_auto import I2CConnection
from periph.chips.power.ina226 import INA226Minimal
import time

connection = I2CConnection(0x40)
ina = INA226Minimal(connection)

while True:
    print(ina.voltage(), ina.current(), ina.power())
    time.sleep(1)
```

`I2CConnection` above resolves to the right platform implementation automatically (MicroPython `machine.I2C`, CircuitPython `busio.I2C`, or Linux `/dev/i2c-N`).

Each chip exposes two classes:

- `*Minimal` — primary use case, works out of the box with sensible defaults
- `*Full` — complete chip functionality, extends Minimal

## Supported chips

| Chip | Category | Description |
|------|----------|-------------|
| 23X1024 | Memory | 23LC1024 / 23A1024 1-Mbit SPI serial SRAM |
| 24AA02UID | Memory | 2K I2C EEPROM with 32-bit unique serial number |
| 47XXX | Memory | 47L04/47C04/47L16/47C16 4/16 Kbit I2C EERAM |
| AD5243 | ADC/DAC | Dual digital potentiometer |
| AD5248 | ADC/DAC | Dual 256-position I²C digital rheostat |
| AD5251 | ADC/DAC | Dual digital potentiometer |
| AD5252 | ADC/DAC | Dual digital potentiometer |
| AD7705 | ADC/DAC | 2-channel, 16-bit sigma-delta ADC |
| AD7706 | ADC/DAC | 3-channel, 16-bit sigma-delta ADC |
| ADE7953 | Power monitor | Single-phase metering IC |
| ADS1013 | ADC/DAC | 12-bit ADC |
| ADS1014 | ADC/DAC | 12-bit ADC |
| ADS1113 | ADC/DAC | Single-shot AIN0 − AIN1 at ±2.048 V, 128 SPS. |
| ADS1114 | ADC/DAC | Single-shot AIN0 − AIN1 at ±2.048 V, 128 SPS. |
| ADS1115 | ADC/DAC | Single-shot single-ended reads at ±2.048 V, 128 SPS. |
| ADS7828 | ADC/DAC | 12-bit ADC |
| ADXL345 | Accelerometer | 3-axis accelerometer |
| ADXL362 | Accelerometer | Read X, Y, Z acceleration in *g*. |
| AHT10 | Environmental sensor | Temperature and humidity sensor |
| AHT20 | Environmental sensor | Temperature and humidity sensor |
| AHT21 | Environmental sensor | Temperature and humidity sensor |
| AK8975 | Magnetometer | 3-axis magnetometer, the field in µT with one call. |
| AM2315 | Environmental sensor | Humidity and temperature sensor |
| AM2320 | Environmental sensor | Humidity and temperature sensor |
| APA102 | LED driver | Addressable RGB LED strip |
| APDS-9930 | Light sensor | Ambient light and proximity sensor |
| APDS9250 | Light sensor | APDS-9250 colour sensor |
| APDS9960 | Light sensor | APDS-9960 digital proximity, ambient light, RGB and gesture sensor |
| AS5600 | Magnetometer | 12-bit programmable contactless rotary position sensor |
| AS7262 | Color sensor | 6-channel visible spectral sensor |
| AT24C02N | Memory | 2 Kbit (256 B) I2C EEPROM |
| AT24C64 | Memory | 64 Kbit (8 KiB) I2C EEPROM |
| AXP2101 | Power monitor | PMIC |
| BH1750 | Light sensor | BH1750FVI ambient light sensor |
| BMA150 | Accelerometer | 3-axis accelerometer |
| BMA180 | Accelerometer | 3-axis accelerometer |
| BME280 | Environmental sensor | Combined humidity + pressure + temperature sensor |
| BME680 | Environmental sensor | 4-in-1 environmental sensor: temperature, pressure, humidity, gas resistance. |
| BME688 | Environmental sensor | 4-in-1 environmental sensor: temperature, pressure, humidity, gas resistance. |
| BMP085 | Pressure sensor | Piezo-resistive pressure + temperature sensor |
| BMP180 | Pressure sensor | Piezo-resistive pressure + temperature sensor |
| BMP280 | Pressure sensor | Piezo-resistive pressure + temperature sensor |
| BMP384 | Pressure sensor | High-precision barometric pressure and temperature sensor |
| BMP581 | Pressure sensor | MEMS barometric pressure + temperature sensor |
| BNO055 | IMU | Fused Euler angles. |
| BQ32000 | RTC | Real-time clock |
| BU9796 | Display driver | Segment LCD driver |
| CAT24C512 | Memory | 512 Kbit (64 KiB) I2C EEPROM |
| CAT5171 | ADC/DAC | Digital potentiometer |
| CCS811 | Gas sensor | I²C indoor air quality gas sensor (ScioSense / ams) |
| CS43L22 | ADC/DAC | Stereo DAC |
| DHT11 | Humidity sensor | Combined temperature and humidity sensor |
| DRV2605 | Motor driver | Haptic driver |
| DRV8830 | Motor driver | Low-voltage motor driver |
| DS1307 | RTC | Real-time clock |
| DS1371 | RTC | Binary counter clock |
| DS1881 | ADC/DAC | Dual audio potentiometer |
| DS3231 | RTC | Extremely accurate I2C RTC/TCXO/crystal |
| DS3502 | ADC/DAC | Digital potentiometer |
| ENS160 | Gas sensor | Digital multi-gas sensor |
| ES8311 | ADC/DAC | Bring-up for voice playback and recording. |
| FXAS21002C | Gyroscope | Three-axis MEMS gyroscope |
| FXOS8700 | Accelerometer | Acceleration and magnetic field. |
| GC9A01 | Display driver | TFT controller |
| HD44780 | Display driver | Character LCD (and SPLC780D, AiP31068, RW1063) |
| HDC1008 | Humidity sensor | Minimal interface: one call reads temperature and humidity. |
| HDC1080 | Humidity sensor | Minimal interface: one call reads temperature and humidity. |
| HMC5883L | Magnetometer | 3-axis magnetometer |
| HS30XX | Humidity sensor | Humidity and temperature sensor |
| HS40XX | Humidity sensor | Humidity and temperature sensor |
| HT16K33 | LED driver | 16x8 LED matrix driver |
| HTS221 | Humidity sensor | Relative humidity and temperature sensor |
| HTU21DF | Humidity sensor | HTU21D-F humidity and temperature sensor |
| HTU31D | Humidity sensor | Humidity and temperature sensor |
| HUB75_PANEL | LED driver | One HUB75 panel that can be filled with a colour. |
| HX710A | ADC/DAC | 24-bit ADC |
| HX710B | ADC/DAC | 24-bit ADC |
| HX711 | ADC/DAC | 24-bit ADC |
| HY3131 | ADC/DAC | — minimal interface: AD1 differential voltage. |
| ICM20948 | IMU | Acceleration and angular rate. |
| IL0373 | Display driver | Black/white e-paper controller |
| IL0376F | Display driver | Black/white/red e-paper controller |
| IL0398 | Display driver | Black/white e-paper controller |
| IL3820 | Display driver | Black/white e-paper controller |
| IL91874 | Display driver | Black/white e-paper controller |
| ILI9341 | Display driver | TFT controller |
| ILI9488 | Display driver | TFT controller |
| INA219 | Power monitor | 26V, 12-bit current/voltage/power monitor |
| INA226 | Power monitor | 36V, 16-bit current/voltage/power monitor |
| INA260 | Power monitor | 36V, 16-bit current/voltage/power monitor with integrated shunt |
| INA3221 | Power monitor | Three-channel 26V current/voltage/power monitor |
| IS31FL3731 | LED driver | 144-LED matrix driver (CharliePlex) |
| ISL29125 | Color sensor | Colour sensor |
| IST8310 | Magnetometer | 3-axis magnetometer, the field in µT with one call. |
| ITG3200 | Gyroscope | Three-axis gyroscope |
| L3G4200D | Gyroscope | Three-axis MEMS gyroscope |
| L3GD20H | Gyroscope | (and L3GD20) three-axis MEMS gyroscope |
| LC709203F | Power monitor | 1-cell Li-ion fuel gauge |
| LIS3DH | Accelerometer | 3-axis accelerometer |
| LM25066 | Power monitor | Hot-swap controller / PMBus power monitor |
| LM75B | Temperature sensor | Digital temperature sensor |
| LPS22DF | Pressure sensor | Absolute pressure and temperature sensor |
| LPS22HB | Pressure sensor | MEMS nano absolute pressure sensor |
| LPS28DFW | Pressure sensor | Dual full-scale digital barometer |
| LPS33HW | Pressure sensor | Water-resistant MEMS absolute pressure sensor |
| LSM303 | Accelerometer | Acceleration and magnetic field. |
| LSM6DSL | IMU | Acceleration and angular rate. |
| LTC4151 | Power monitor | 7–80 V high-side current and voltage monitor |
| MAG3110 | Magnetometer | 3-axis magnetometer, the field in µT with one call. |
| MAX17048 | Power monitor | / MAX17049 lithium fuel gauge (ModelGauge) |
| MAX31341 | RTC | Real-time clock |
| MAX44009 | Light sensor | Ambient light sensor |
| MB85RC | Memory | MB85RC256V 256 Kbit (32 KiB) I2C FRAM |
| MCP23008 | IO expander | 8-bit I/O port expander (I²C) |
| MCP23017 | IO expander | 16-bit I/O port expander |
| MCP2515 | Comms | Send/recv with default configuration. |
| MCP3422 | ADC/DAC | ADC |
| MCP4725 | ADC/DAC | Single-channel 12-bit voltage-output DAC |
| MCP4728 | ADC/DAC | Quad-channel 12-bit voltage-output DAC |
| MCP4XXX | ADC/DAC | Family |
| MCP7940N | RTC | Real-time clock |
| MCP9808 | Temperature sensor | ±0.5°C maximum accuracy digital temperature sensor |
| MFRC522 | RFID/NFC | 13.56 MHz RFID/NFC reader |
| MLX90614 | Temperature sensor | IR thermometer |
| MLX90632 | Temperature sensor | Object and ambient temperature with one call. |
| MLX90640 | Temperature sensor | A complete 24 × 32 thermal image with one call. |
| MMA8451Q | Accelerometer | 3-axis accelerometer |
| MPL115A2 | Pressure sensor | Miniature I2C digital barometer (50-115 kPa) |
| MPL3115A2 | Pressure sensor | I²C barometric pressure / altitude / temperature sensor |
| MPR121 | Other | Capacitive touch controller |
| MPU-6050 | IMU | 6-axis MotionTracking device (accelerometer + gyroscope) |
| MPU-9250 | IMU | 9-axis MotionTracking device (accelerometer + gyroscope) |
| MPU-9255 | IMU | 9-axis MotionTracking device (accelerometer + gyroscope) |
| MS5607 | Pressure sensor | Barometric pressure sensor |
| MS5611 | Pressure sensor | Barometric pressure sensor |
| MX25L12845E | Memory | — minimal driver: byte-addressed read, erase-aware write. |
| NEO-6 | GNSS/GPS | U-blox NEO-6 GNSS receiver: NMEA position, altitude, and fix status. |
| PCA6408A | IO expander | 8-bit I/O expander (I²C / SMBus) |
| PCA6416A | IO expander | 16-bit I/O expander (I²C / SMBus) |
| PCA9536 | IO expander | 4-bit I/O expander (I²C / SMBus) |
| PCA9539 | IO expander | 16-bit I/O expander (I²C / SMBus) |
| PCA9541 | Other | Bus selector |
| PCA9685 | LED driver | 16-channel, 12-bit PWM LED/servo controller |
| PCD8544 | Display driver | LCD controller-driver — minimal interface (4-wire SPI). |
| PCF2116 | Display driver | Character LCD controller/driver |
| PCF2119 | Display driver | PCF2119x / PCF2113x character LCD controller/driver with icons |
| PCF85063A | RTC | Low-power I2C real-time clock |
| PCF8523 | RTC | Low-power I2C real-time clock |
| PCF8563 | RTC | Real-time clock |
| PCF8566 | Display driver | LCD segment driver |
| PCF8573 | RTC | Clock/calendar |
| PCF8574 | IO expander | 8-bit quasi-bidirectional I/O port expander |
| PCF8575 | IO expander | 16-bit quasi-bidirectional I/O port expander |
| PCF8576 | Display driver | 40x4 universal LCD segment driver |
| PCF8577C | Display driver | LCD driver — minimal interface (32 segments, direct drive). |
| PCF8578 | Display driver | Row/column LCD dot-matrix driver |
| PCF8579 | Display driver | LCD column driver |
| PCF8591 | ADC/DAC | 8-bit quad ADC + DAC |
| PN532 | RFID/NFC | NFC/RFID reader |
| QMI8658A | IMU | Acceleration and angular rate. |
| RDA5807M | Comms | Single-chip FM stereo radio tuner |
| RFM9x | Comms | 868/915 MHz HF band, max SF=12. |
| RRH46410 | Gas sensor | Indoor air quality sensor |
| RRH62000 | Gas sensor | Air-quality module |
| SAA1064 | LED driver | 4-digit LED driver |
| SCD30 | Gas sensor | CO₂ sensor module |
| SCD40 | Gas sensor | CO₂ sensor |
| SCD41 | Gas sensor | CO₂ sensor |
| SD_SPI | Memory | SD card in SPI mode |
| SGP30 | Gas sensor | Gas sensor |
| SGP40 | Gas sensor | VOC sensor |
| SH1106 | Display driver | 132 x 64 OLED controller-driver — minimal interface (I²C). |
| SH1107 | Display driver | 128 x 128 OLED controller-driver — minimal interface (I²C). |
| SHT31 | Humidity sensor | Temperature and humidity sensor |
| SHTC3 | Humidity sensor | Humidity and temperature sensor |
| SI1132 | Light sensor | UV index and ambient light sensor |
| SI1133 | Light sensor | UV and ambient light sensor |
| SI1145 | Light sensor | Proximity / UV / ambient light sensor |
| SI4703 | Comms | Si4702/03 minimal driver: tune, set the volume, mute, seek. |
| SI7021 | Humidity sensor | Humidity and temperature sensor |
| SK6812RGBW | LED driver | Addressable RGBW LED strip |
| SPL06 | Pressure sensor | SPL06-007 I²C barometric pressure and temperature sensor (Goertek) |
| SPS30 | Gas sensor | Particulate matter sensor |
| SSD1305 | Display driver | 132 x 64 OLED controller-driver — minimal interface (I²C). |
| SSD1306 | Display driver | 128 x 64 OLED controller-driver — minimal interface (I²C). |
| SSD1309 | Display driver | 128 x 64 OLED controller-driver — minimal interface (I²C). |
| SSD1312 | Display driver | 128 x 64 OLED controller-driver — minimal interface (I²C). |
| SSD1315 | Display driver | 128 x 64 OLED controller-driver — minimal interface (I²C). |
| SSD1327 | Display driver | 128 x 128 16-gray OLED controller-driver — minimal interface (I²C). |
| SSD1331 | Display driver | 96 x 64 RGB OLED controller |
| SSD1351 | Display driver | 128 x 128 RGB OLED controller |
| SSD1675A | Display driver | / IL3897 black/white/red e-paper controller |
| SSD1677 | Display driver | Black/white/red e-paper controller |
| SSD1680 | Display driver | Black/white/red e-paper controller |
| SSD1681 | Display driver | Black/white/red e-paper controller |
| ST25DV | RFID/NFC | Dynamic NFC tag — minimal interface: user memory as a byte store. |
| ST7032 | Display driver | Character LCD controller (I2C, 3.3 V) |
| ST7036 | Display driver | Character LCD controller |
| ST7565 | Display driver | ST7565R 132 x 65 LCD controller-driver — minimal interface (4-wire SPI). |
| ST7735 | Display driver | TFT controller |
| ST7789 | Display driver | TFT controller |
| ST7796S | Display driver | TFT controller |
| STDS75 | Temperature sensor | Digital temperature sensor |
| SX1272 | Comms | Minimal driver: send and receive LoRa packets (SF 6-12). |
| TCA9554 | IO expander | 8-bit I/O expander (I²C / SMBus) |
| TEA5767 | Comms | Single-chip FM stereo radio |
| TMC2130 | Motor driver | Trinamic TMC2130 stepper driver over SPI. |
| TMC2208 | Motor driver | Trinamic TMC2202 / TMC2208 / TMC2224 stepper driver over single-wire UART. |
| TMC2209 | Motor driver | Trinamic TMC2209 stepper driver over single-wire UART. |
| TMC5160 | Motor driver | Trinamic TMC5160 stepper controller/driver over SPI or single-wire UART. |
| TMP007 | Temperature sensor | Infrared temperature sensor |
| TMP102 | Temperature sensor | 12-bit digital temperature sensor |
| TMP117 | Temperature sensor | ±0.1°C high-accuracy digital temperature sensor |
| TPIC6B595 | IO expander | 8-bit power SIPO shift register |
| TSL2561 | Light sensor | Two-channel ambient light sensor |
| TSL2591 | Light sensor | High-dynamic-range ambient light sensor |
| UC1611S | Display driver | Graphic LCD controller-driver |
| UC1701 | Display driver | UC1701x 132 x 65 LCD controller-driver — minimal interface (4-wire SPI). |
| UC8159 | Display driver | Seven-colour e-paper controller |
| UC8176 | Display driver | Black/white e-paper controller |
| UC8179 | Display driver | Black/white/red e-paper controller |
| UC8276C | Display driver | Black/white/red e-paper controller |
| VCNL4040 | Light sensor | Proximity and ambient light sensor |
| VCNL4200 | Light sensor | Proximity and ambient light sensor |
| VEML6070 | Light sensor | UVA light sensor (Vishay) |
| VEML6075 | Light sensor | UVA/UVB sensor |
| VEML7700 | Light sensor | Ambient light sensor |
| VL53L0X | Time-of-flight | Time-of-Flight ranging sensor |
| VL53L1X | Time-of-flight | Time-of-Flight ranging sensor |
| VL6180X | Time-of-flight | Proximity sensor |
| WS2812B | LED driver | Addressable RGB LED strip |
| WS2814 | LED driver | Addressable RGBW LED strip |

## Links

- [GitHub](https://github.com/tuhde/Periph)
