# periph

JavaScript drivers for peripheral chips (sensors, actuators, and other ICs) connected via I²C, SPI, or UART. Runs on Linux and any Node.js host.

## Install

```sh
npm install periph
```

## Usage

Drivers are accessed by path — require the chip module directly:

```js
const { INA226Minimal } = require('periph/src/chips/power/ina226');
const { I2CConnection } = require('periph/src/connection/i2c');

const connection = new I2CConnection(1, 0x40);  // I2C bus 1, address 0x40
const sensor     = new INA226Minimal(connection);
console.log(await sensor.power());  // watts
```

Each chip exposes two classes:

- `*Minimal` — primary use case, works out of the box with sensible defaults
- `*Full` — complete chip functionality, extends Minimal

## Supported chips

| Chip | Category | Require path |
|------|----------|-------------|
| 23X1024 | Memory | `periph/src/chips/memory/_23x1024` |
| 24AA02UID | Memory | `periph/src/chips/memory/_24aa02uid` |
| 47XXX | Memory | `periph/src/chips/memory/_47xxx` |
| AD5243 | ADC/DAC | `periph/src/chips/adc_dac/ad5243` |
| AD5248 | ADC/DAC | `periph/src/chips/adc_dac/ad5248` |
| AD5251 | ADC/DAC | `periph/src/chips/adc_dac/ad5251` |
| AD5252 | ADC/DAC | `periph/src/chips/adc_dac/ad5252` |
| AD7705 | ADC/DAC | `periph/src/chips/adc_dac/ad7705` |
| AD7706 | ADC/DAC | `periph/src/chips/adc_dac/ad7706` |
| ADE7953 | Power monitor | `periph/src/chips/power/ade7953` |
| ADS1013 | ADC/DAC | `periph/src/chips/adc_dac/ads1013` |
| ADS1014 | ADC/DAC | `periph/src/chips/adc_dac/ads1014` |
| ADS1113 | ADC/DAC | `periph/src/chips/adc_dac/ads1113` |
| ADS1114 | ADC/DAC | `periph/src/chips/adc_dac/ads1114` |
| ADS1115 | ADC/DAC | `periph/src/chips/adc_dac/ads1115` |
| ADS7828 | ADC/DAC | `periph/src/chips/adc_dac/ads7828` |
| ADXL345 | Accelerometer | `periph/src/chips/accelerometer/adxl345` |
| ADXL362 | Accelerometer | `periph/src/chips/accelerometer/adxl362` |
| AHT10 | Environmental sensor | `periph/src/chips/environmental/aht10` |
| AHT20 | Environmental sensor | `periph/src/chips/environmental/aht20` |
| AHT21 | Environmental sensor | `periph/src/chips/environmental/aht21` |
| AK8975 | Magnetometer | `periph/src/chips/magnetometer/ak8975` |
| AM2315 | Environmental sensor | `periph/src/chips/environmental/am2315` |
| AM2320 | Environmental sensor | `periph/src/chips/environmental/am2320` |
| APA102 | LED driver | `periph/src/chips/led/apa102` |
| APDS-9930 | Light sensor | `periph/src/chips/light/apds-9930` |
| APDS9250 | Light sensor | `periph/src/chips/light/apds9250` |
| APDS9960 | Light sensor | `periph/src/chips/light/apds9960` |
| AS5600 | Magnetometer | `periph/src/chips/magnetometer/as5600` |
| AS7262 | Color sensor | `periph/src/chips/color/as7262` |
| AT24C02N | Memory | `periph/src/chips/memory/at24c02n` |
| AT24C64 | Memory | `periph/src/chips/memory/at24c64` |
| AXP2101 | Power monitor | `periph/src/chips/power/axp2101` |
| BH1750 | Light sensor | `periph/src/chips/light/bh1750` |
| BMA150 | Accelerometer | `periph/src/chips/accelerometer/bma150` |
| BMA180 | Accelerometer | `periph/src/chips/accelerometer/bma180` |
| BME280 | Environmental sensor | `periph/src/chips/environmental/bme280` |
| BME680 | Environmental sensor | `periph/src/chips/environmental/bme680` |
| BME688 | Environmental sensor | `periph/src/chips/environmental/bme688` |
| BMP085 | Pressure sensor | `periph/src/chips/pressure/bmp085` |
| BMP180 | Pressure sensor | `periph/src/chips/pressure/bmp180` |
| BMP280 | Pressure sensor | `periph/src/chips/pressure/bmp280` |
| BMP384 | Pressure sensor | `periph/src/chips/pressure/bmp384` |
| BMP581 | Pressure sensor | `periph/src/chips/pressure/bmp581` |
| BNO055 | IMU | `periph/src/chips/imu/bno055` |
| BQ32000 | RTC | `periph/src/chips/rtc/bq32000` |
| BU9796 | Display driver | `periph/src/chips/display/bu9796` |
| CAT24C512 | Memory | `periph/src/chips/memory/cat24c512` |
| CAT5171 | ADC/DAC | `periph/src/chips/adc_dac/cat5171` |
| CCS811 | Gas sensor | `periph/src/chips/gas/ccs811` |
| CS43L22 | ADC/DAC | `periph/src/chips/adc_dac/cs43l22` |
| DHT11 | Humidity sensor | `periph/src/chips/humidity/dht11` |
| DRV2605 | Motor driver | `periph/src/chips/motor/drv2605` |
| DRV8830 | Motor driver | `periph/src/chips/motor/drv8830` |
| DS1307 | RTC | `periph/src/chips/rtc/ds1307` |
| DS1371 | RTC | `periph/src/chips/rtc/ds1371` |
| DS1881 | ADC/DAC | `periph/src/chips/adc_dac/ds1881` |
| DS3231 | RTC | `periph/src/chips/rtc/ds3231` |
| DS3502 | ADC/DAC | `periph/src/chips/adc_dac/ds3502` |
| ENS160 | Gas sensor | `periph/src/chips/gas/ens160` |
| ES8311 | ADC/DAC | `periph/src/chips/adc_dac/es8311` |
| FXAS21002C | Gyroscope | `periph/src/chips/gyroscope/fxas21002c` |
| FXOS8700 | Accelerometer | `periph/src/chips/accelerometer/fxos8700` |
| GC9A01 | Display driver | `periph/src/chips/display/gc9a01` |
| HD44780 | Display driver | `periph/src/chips/display/hd44780` |
| HDC1008 | Humidity sensor | `periph/src/chips/humidity/hdc1008` |
| HDC1080 | Humidity sensor | `periph/src/chips/humidity/hdc1080` |
| HMC5883L | Magnetometer | `periph/src/chips/magnetometer/hmc5883l` |
| HS30XX | Humidity sensor | `periph/src/chips/humidity/hs30xx` |
| HS40XX | Humidity sensor | `periph/src/chips/humidity/hs40xx` |
| HT16K33 | LED driver | `periph/src/chips/led/ht16k33` |
| HTS221 | Humidity sensor | `periph/src/chips/humidity/hts221` |
| HTU21DF | Humidity sensor | `periph/src/chips/humidity/htu21df` |
| HTU31D | Humidity sensor | `periph/src/chips/humidity/htu31d` |
| HX710A | ADC/DAC | `periph/src/chips/adc_dac/hx710a` |
| HX710B | ADC/DAC | `periph/src/chips/adc_dac/hx710b` |
| HX711 | ADC/DAC | `periph/src/chips/adc_dac/hx711` |
| HY3131 | ADC/DAC | `periph/src/chips/adc_dac/hy3131` |
| ICM20948 | IMU | `periph/src/chips/imu/icm20948` |
| IL0373 | Display driver | `periph/src/chips/display/il0373` |
| IL0376F | Display driver | `periph/src/chips/display/il0376f` |
| IL0398 | Display driver | `periph/src/chips/display/il0398` |
| IL3820 | Display driver | `periph/src/chips/display/il3820` |
| IL91874 | Display driver | `periph/src/chips/display/il91874` |
| ILI9341 | Display driver | `periph/src/chips/display/ili9341` |
| ILI9488 | Display driver | `periph/src/chips/display/ili9488` |
| INA219 | Power monitor | `periph/src/chips/power/ina219` |
| INA226 | Power monitor | `periph/src/chips/power/ina226` |
| INA260 | Power monitor | `periph/src/chips/power/ina260` |
| INA3221 | Power monitor | `periph/src/chips/power/ina3221` |
| IS31FL3731 | LED driver | `periph/src/chips/led/is31fl3731` |
| ISL29125 | Color sensor | `periph/src/chips/color/isl29125` |
| IST8310 | Magnetometer | `periph/src/chips/magnetometer/ist8310` |
| ITG3200 | Gyroscope | `periph/src/chips/gyroscope/itg3200` |
| L3G4200D | Gyroscope | `periph/src/chips/gyroscope/l3g4200d` |
| L3GD20H | Gyroscope | `periph/src/chips/gyroscope/l3gd20h` |
| LC709203F | Power monitor | `periph/src/chips/power/lc709203f` |
| LIS3DH | Accelerometer | `periph/src/chips/accelerometer/lis3dh` |
| LM25066 | Power monitor | `periph/src/chips/power/lm25066` |
| LM75B | Temperature sensor | `periph/src/chips/temperature/lm75b` |
| LPS22DF | Pressure sensor | `periph/src/chips/pressure/lps22df` |
| LPS22HB | Pressure sensor | `periph/src/chips/pressure/lps22hb` |
| LPS28DFW | Pressure sensor | `periph/src/chips/pressure/lps28dfw` |
| LPS33HW | Pressure sensor | `periph/src/chips/pressure/lps33hw` |
| LSM303 | Accelerometer | `periph/src/chips/accelerometer/lsm303` |
| LSM6DSL | IMU | `periph/src/chips/imu/lsm6dsl` |
| LTC4151 | Power monitor | `periph/src/chips/power/ltc4151` |
| MAG3110 | Magnetometer | `periph/src/chips/magnetometer/mag3110` |
| MAX17048 | Power monitor | `periph/src/chips/power/max17048` |
| MAX31341 | RTC | `periph/src/chips/rtc/max31341` |
| MAX44009 | Light sensor | `periph/src/chips/light/max44009` |
| MB85RC | Memory | `periph/src/chips/memory/mb85rc` |
| MCP23008 | IO expander | `periph/src/chips/io_expander/mcp23008` |
| MCP23017 | IO expander | `periph/src/chips/io_expander/mcp23017` |
| MCP2515 | Comms | `periph/src/chips/comms/mcp2515` |
| MCP3422 | ADC/DAC | `periph/src/chips/adc_dac/mcp3422` |
| MCP4725 | ADC/DAC | `periph/src/chips/adc_dac/mcp4725` |
| MCP4728 | ADC/DAC | `periph/src/chips/adc_dac/mcp4728` |
| MCP4XXX | ADC/DAC | `periph/src/chips/adc_dac/mcp4xxx` |
| MCP7940N | RTC | `periph/src/chips/rtc/mcp7940n` |
| MCP9808 | Temperature sensor | `periph/src/chips/temperature/mcp9808` |
| MFRC522 | RFID/NFC | `periph/src/chips/rfid/mfrc522` |
| MLX90614 | Temperature sensor | `periph/src/chips/temperature/mlx90614` |
| MLX90632 | Temperature sensor | `periph/src/chips/temperature/mlx90632` |
| MLX90640 | Temperature sensor | `periph/src/chips/temperature/mlx90640` |
| MMA8451Q | Accelerometer | `periph/src/chips/accelerometer/mma8451q` |
| MPL115A2 | Pressure sensor | `periph/src/chips/pressure/mpl115a2` |
| MPL3115A2 | Pressure sensor | `periph/src/chips/pressure/mpl3115a2` |
| MPR121 | Other | `periph/src/chips/other/mpr121` |
| MPU6050 | IMU | `periph/src/chips/imu/mpu6050` |
| MPU9250 | IMU | `periph/src/chips/imu/mpu9250` |
| MPU9255 | IMU | `periph/src/chips/imu/mpu9255` |
| MS5607 | Pressure sensor | `periph/src/chips/pressure/ms5607` |
| MS5611 | Pressure sensor | `periph/src/chips/pressure/ms5611` |
| MX25L12845E | Memory | `periph/src/chips/memory/mx25l12845e` |
| NEO6 | GNSS/GPS | `periph/src/chips/gnss/neo6` |
| NEOPIXELRGBBASE | LED driver | `periph/src/chips/led/_NeoPixelRGBBase` |
| NEOPIXELRGBWBASE | LED driver | `periph/src/chips/led/_NeoPixelRGBWBase` |
| PCA6408A | IO expander | `periph/src/chips/io_expander/pca6408a` |
| PCA6416A | IO expander | `periph/src/chips/io_expander/pca6416a` |
| PCA9536 | IO expander | `periph/src/chips/io_expander/pca9536` |
| PCA9539 | IO expander | `periph/src/chips/io_expander/pca9539` |
| PCA9541 | Other | `periph/src/chips/other/pca9541` |
| PCA9685 | LED driver | `periph/src/chips/led/pca9685` |
| PCD8544 | Display driver | `periph/src/chips/display/pcd8544` |
| PCF2116 | Display driver | `periph/src/chips/display/pcf2116` |
| PCF2119 | Display driver | `periph/src/chips/display/pcf2119` |
| PCF85063A | RTC | `periph/src/chips/rtc/pcf85063a` |
| PCF8523 | RTC | `periph/src/chips/rtc/pcf8523` |
| PCF8563 | RTC | `periph/src/chips/rtc/pcf8563` |
| PCF8566 | Display driver | `periph/src/chips/display/pcf8566` |
| PCF8573 | RTC | `periph/src/chips/rtc/pcf8573` |
| PCF8574 | IO expander | `periph/src/chips/io_expander/pcf8574` |
| PCF8575 | IO expander | `periph/src/chips/io_expander/pcf8575` |
| PCF8576 | Display driver | `periph/src/chips/display/pcf8576` |
| PCF8577C | Display driver | `periph/src/chips/display/pcf8577c` |
| PCF8578 | Display driver | `periph/src/chips/display/pcf8578` |
| PCF8579 | Display driver | `periph/src/chips/display/pcf8579` |
| PCF8591 | ADC/DAC | `periph/src/chips/adc_dac/pcf8591` |
| PN532 | RFID/NFC | `periph/src/chips/rfid/pn532` |
| QMI8658A | IMU | `periph/src/chips/imu/qmi8658a` |
| RDA5807M | Comms | `periph/src/chips/comms/rda5807m` |
| RFM9X | Comms | `periph/src/chips/comms/rfm9x` |
| RRH46410 | Gas sensor | `periph/src/chips/gas/rrh46410` |
| RRH62000 | Gas sensor | `periph/src/chips/gas/rrh62000` |
| SAA1064 | LED driver | `periph/src/chips/led/saa1064` |
| SCD30 | Gas sensor | `periph/src/chips/gas/scd30` |
| SCD40 | Gas sensor | `periph/src/chips/gas/scd40` |
| SCD41 | Gas sensor | `periph/src/chips/gas/scd41` |
| SD_SPI | Memory | `periph/src/chips/memory/sd_spi` |
| SGP30 | Gas sensor | `periph/src/chips/gas/sgp30` |
| SGP40 | Gas sensor | `periph/src/chips/gas/sgp40` |
| SH1106 | Display driver | `periph/src/chips/display/sh1106` |
| SH1107 | Display driver | `periph/src/chips/display/sh1107` |
| SHT31 | Humidity sensor | `periph/src/chips/humidity/sht31` |
| SHTC3 | Humidity sensor | `periph/src/chips/humidity/shtc3` |
| SI1132 | Light sensor | `periph/src/chips/light/si1132` |
| SI1133 | Light sensor | `periph/src/chips/light/si1133` |
| SI1145 | Light sensor | `periph/src/chips/light/si1145` |
| SI4703 | Comms | `periph/src/chips/comms/si4703` |
| SI7021 | Humidity sensor | `periph/src/chips/humidity/si7021` |
| SK6812RGBW | LED driver | `periph/src/chips/led/sk6812rgbw` |
| SPL06 | Pressure sensor | `periph/src/chips/pressure/spl06` |
| SPS30 | Gas sensor | `periph/src/chips/gas/sps30` |
| SSD1305 | Display driver | `periph/src/chips/display/ssd1305` |
| SSD1306 | Display driver | `periph/src/chips/display/ssd1306` |
| SSD1309 | Display driver | `periph/src/chips/display/ssd1309` |
| SSD1312 | Display driver | `periph/src/chips/display/ssd1312` |
| SSD1315 | Display driver | `periph/src/chips/display/ssd1315` |
| SSD1327 | Display driver | `periph/src/chips/display/ssd1327` |
| SSD1331 | Display driver | `periph/src/chips/display/ssd1331` |
| SSD1351 | Display driver | `periph/src/chips/display/ssd1351` |
| SSD1675A | Display driver | `periph/src/chips/display/ssd1675a` |
| SSD1677 | Display driver | `periph/src/chips/display/ssd1677` |
| SSD1680 | Display driver | `periph/src/chips/display/ssd1680` |
| SSD1681 | Display driver | `periph/src/chips/display/ssd1681` |
| ST25DV | RFID/NFC | `periph/src/chips/rfid/st25dv` |
| ST7032 | Display driver | `periph/src/chips/display/st7032` |
| ST7036 | Display driver | `periph/src/chips/display/st7036` |
| ST7565 | Display driver | `periph/src/chips/display/st7565` |
| ST7735 | Display driver | `periph/src/chips/display/st7735` |
| ST7789 | Display driver | `periph/src/chips/display/st7789` |
| ST7796S | Display driver | `periph/src/chips/display/st7796s` |
| STDS75 | Temperature sensor | `periph/src/chips/temperature/stds75` |
| SX1272 | Comms | `periph/src/chips/comms/sx1272` |
| TCA9554 | IO expander | `periph/src/chips/io_expander/tca9554` |
| TEA5767 | Comms | `periph/src/chips/comms/tea5767` |
| TMC2130 | Motor driver | `periph/src/chips/motor/tmc2130` |
| TMC2208 | Motor driver | `periph/src/chips/motor/tmc2208` |
| TMC2209 | Motor driver | `periph/src/chips/motor/tmc2209` |
| TMC5160 | Motor driver | `periph/src/chips/motor/tmc5160` |
| TMP007 | Temperature sensor | `periph/src/chips/temperature/tmp007` |
| TMP102 | Temperature sensor | `periph/src/chips/temperature/tmp102` |
| TMP117 | Temperature sensor | `periph/src/chips/temperature/tmp117` |
| TPIC6B595 | IO expander | `periph/src/chips/io_expander/tpic6b595` |
| TSL2561 | Light sensor | `periph/src/chips/light/tsl2561` |
| TSL2591 | Light sensor | `periph/src/chips/light/tsl2591` |
| UC1611S | Display driver | `periph/src/chips/display/uc1611s` |
| UC1701 | Display driver | `periph/src/chips/display/uc1701` |
| UC8159 | Display driver | `periph/src/chips/display/uc8159` |
| UC8176 | Display driver | `periph/src/chips/display/uc8176` |
| UC8179 | Display driver | `periph/src/chips/display/uc8179` |
| UC8276C | Display driver | `periph/src/chips/display/uc8276c` |
| VCNL4040 | Light sensor | `periph/src/chips/light/vcnl4040` |
| VCNL4200 | Light sensor | `periph/src/chips/light/vcnl4200` |
| VEML6070 | Light sensor | `periph/src/chips/light/veml6070` |
| VEML6075 | Light sensor | `periph/src/chips/light/veml6075` |
| VEML7700 | Light sensor | `periph/src/chips/light/veml7700` |
| VL53L0X | Time-of-flight | `periph/src/chips/tof/vl53l0x` |
| VL53L1X | Time-of-flight | `periph/src/chips/tof/vl53l1x` |
| VL6180X | Time-of-flight | `periph/src/chips/tof/vl6180x` |
| WS2812B | LED driver | `periph/src/chips/led/ws2812b` |
| WS2814 | LED driver | `periph/src/chips/led/ws2814` |

## Links

- [GitHub](https://github.com/tuhde/Periph)
- [Node-RED nodes](https://www.npmjs.com/search?q=node-red-contrib-periph)
