# Periph

Peripheral chip drivers for Arduino (I2C/SPI).

Drivers for sensors and actuators connected via I2C or SPI transports.

> This library is generated from [tuhde/Periph](https://github.com/tuhde/Periph) on every release. Please open issues and pull requests there.

## Install

Arduino IDE: **Sketch → Include Library → Manage Libraries…**, search for `Periph`.

Or manually: clone/download this repository into your `libraries/Periph` folder.

## Usage

```cpp
#include <Wire.h>
#include <Periph.h>

I2CConnection connection(Wire, 0x40);
INA219Minimal ina(connection);

void setup() {
    Wire.begin();
}

void loop() {
    Serial.println(ina.power());  // watts
    delay(1000);
}
```

Each chip exposes two classes:

- `*Minimal` — primary use case, works out of the box with sensible defaults
- `*Full` — complete chip functionality, extends Minimal

## Supported chips

| Chip | Category | Header |
|------|----------|--------|
| 23X1024 | Memory | `chips/memory/23X1024.h` |
| 24AA02UID | Memory | `chips/memory/24AA02UID.h` |
| 47XXX | Memory | `chips/memory/47XXX.h` |
| AD5243 | ADC/DAC | `chips/adc_dac/AD5243.h` |
| AD5248 | ADC/DAC | `chips/adc_dac/AD5248.h` |
| AD5251 | ADC/DAC | `chips/adc_dac/AD5251.h` |
| AD5252 | ADC/DAC | `chips/adc_dac/AD5252.h` |
| AD7705 | ADC/DAC | `chips/adc_dac/AD7705.h` |
| AD7706 | ADC/DAC | `chips/adc_dac/AD7706.h` |
| ADE7953 | Power monitor | `chips/power/ADE7953.h` |
| ADS1013 | ADC/DAC | `chips/adc_dac/ADS1013.h` |
| ADS1014 | ADC/DAC | `chips/adc_dac/ADS1014.h` |
| ADS1113 | ADC/DAC | `chips/adc_dac/ADS1113.h` |
| ADS1114 | ADC/DAC | `chips/adc_dac/ADS1114.h` |
| ADS1115 | ADC/DAC | `chips/adc_dac/ADS1115.h` |
| ADS7828 | ADC/DAC | `chips/adc_dac/ADS7828.h` |
| ADXL345 | Accelerometer | `chips/accelerometer/ADXL345.h` |
| ADXL362 | Accelerometer | `chips/accelerometer/ADXL362.h` |
| AHT10 | Environmental sensor | `chips/environmental/AHT10.h` |
| AHT20 | Environmental sensor | `chips/environmental/AHT20.h` |
| AHT21 | Environmental sensor | `chips/environmental/AHT21.h` |
| AK8975 | Magnetometer | `chips/magnetometer/AK8975.h` |
| AM2315 | Environmental sensor | `chips/environmental/AM2315.h` |
| AM2320 | Environmental sensor | `chips/environmental/AM2320.h` |
| APA102 | LED driver | `chips/led/APA102.h` |
| Apds9250 | Light sensor | `chips/light/Apds9250.h` |
| Apds9930 | Light sensor | `chips/light/Apds9930.h` |
| APDS9960 | Light sensor | `chips/light/APDS9960.h` |
| AS5600 | Magnetometer | `chips/magnetometer/AS5600.h` |
| As7262 | Color sensor | `chips/color/As7262.h` |
| AT24C02N | Memory | `chips/memory/AT24C02N.h` |
| AT24C64 | Memory | `chips/memory/AT24C64.h` |
| AXP2101 | Power monitor | `chips/power/AXP2101.h` |
| Bh1750 | Light sensor | `chips/light/Bh1750.h` |
| BMA150 | Accelerometer | `chips/accelerometer/BMA150.h` |
| BMA180 | Accelerometer | `chips/accelerometer/BMA180.h` |
| BME280 | Environmental sensor | `chips/environmental/BME280.h` |
| BME680 | Environmental sensor | `chips/environmental/BME680.h` |
| BME688 | Environmental sensor | `chips/environmental/BME688.h` |
| BMP085 | Pressure sensor | `chips/pressure/BMP085.h` |
| BMP180 | Pressure sensor | `chips/pressure/BMP180.h` |
| BMP280 | Pressure sensor | `chips/pressure/BMP280.h` |
| BMP384 | Pressure sensor | `chips/pressure/BMP384.h` |
| BMP581 | Pressure sensor | `chips/pressure/BMP581.h` |
| BNO055 | IMU | `chips/imu/BNO055.h` |
| BQ32000 | RTC | `chips/rtc/BQ32000.h` |
| BU9796 | Display driver | `chips/display/BU9796.h` |
| CAT24C512 | Memory | `chips/memory/CAT24C512.h` |
| CAT5171 | ADC/DAC | `chips/adc_dac/CAT5171.h` |
| Ccs811 | Gas sensor | `chips/gas/Ccs811.h` |
| CS43L22 | ADC/DAC | `chips/adc_dac/CS43L22.h` |
| DHT11 | Humidity sensor | `chips/humidity/DHT11.h` |
| DRV2605 | Motor driver | `chips/motor/DRV2605.h` |
| DRV8830 | Motor driver | `chips/motor/DRV8830.h` |
| Ds1307 | RTC | `chips/rtc/Ds1307.h` |
| Ds1371 | RTC | `chips/rtc/Ds1371.h` |
| DS1881 | ADC/DAC | `chips/adc_dac/DS1881.h` |
| DS3231 | RTC | `chips/rtc/DS3231.h` |
| DS3502 | ADC/DAC | `chips/adc_dac/DS3502.h` |
| ENS160 | Gas sensor | `chips/gas/ENS160.h` |
| ES8311 | ADC/DAC | `chips/adc_dac/ES8311.h` |
| FXAS21002C | Gyroscope | `chips/gyroscope/FXAS21002C.h` |
| FXOS8700 | Accelerometer | `chips/accelerometer/FXOS8700.h` |
| HD44780 | Display driver | `chips/display/HD44780.h` |
| HDC1008 | Humidity sensor | `chips/humidity/HDC1008.h` |
| HDC1080 | Humidity sensor | `chips/humidity/HDC1080.h` |
| HMC5883L | Magnetometer | `chips/magnetometer/HMC5883L.h` |
| HS30xx | Humidity sensor | `chips/humidity/HS30xx.h` |
| HS40xx | Humidity sensor | `chips/humidity/HS40xx.h` |
| HT16K33 | LED driver | `chips/led/HT16K33.h` |
| Hts221 | Humidity sensor | `chips/humidity/Hts221.h` |
| HTU21DF | Humidity sensor | `chips/humidity/HTU21DF.h` |
| Htu31d | Humidity sensor | `chips/humidity/Htu31d.h` |
| HUB75Panel | LED driver | `chips/led/HUB75Panel.h` |
| HX710A | ADC/DAC | `chips/adc_dac/HX710A.h` |
| HX710B | ADC/DAC | `chips/adc_dac/HX710B.h` |
| HX711 | ADC/DAC | `chips/adc_dac/HX711.h` |
| HY3131 | ADC/DAC | `chips/adc_dac/HY3131.h` |
| ICM20948 | IMU | `chips/imu/ICM20948.h` |
| INA219 | Power monitor | `chips/power/INA219.h` |
| INA226 | Power monitor | `chips/power/INA226.h` |
| INA260 | Power monitor | `chips/power/INA260.h` |
| INA3221 | Power monitor | `chips/power/INA3221.h` |
| Is31fl3731 | LED driver | `chips/led/Is31fl3731.h` |
| Isl29125 | Color sensor | `chips/color/Isl29125.h` |
| IST8310 | Magnetometer | `chips/magnetometer/IST8310.h` |
| ITG3200 | Gyroscope | `chips/gyroscope/ITG3200.h` |
| L3G4200D | Gyroscope | `chips/gyroscope/L3G4200D.h` |
| L3gd20h | Gyroscope | `chips/gyroscope/L3gd20h.h` |
| LC709203F | Power monitor | `chips/power/LC709203F.h` |
| LIS3DH | Accelerometer | `chips/accelerometer/LIS3DH.h` |
| LM25066 | Power monitor | `chips/power/LM25066.h` |
| LM75B | Temperature sensor | `chips/temperature/LM75B.h` |
| LPS22DF | Pressure sensor | `chips/pressure/LPS22DF.h` |
| Lps22hb | Pressure sensor | `chips/pressure/Lps22hb.h` |
| LPS28DFW | Pressure sensor | `chips/pressure/LPS28DFW.h` |
| Lps33hw | Pressure sensor | `chips/pressure/Lps33hw.h` |
| LSM303 | Accelerometer | `chips/accelerometer/LSM303.h` |
| LSM6DSL | IMU | `chips/imu/LSM6DSL.h` |
| LTC4151 | Power monitor | `chips/power/LTC4151.h` |
| MAG3110 | Magnetometer | `chips/magnetometer/MAG3110.h` |
| Max17048 | Power monitor | `chips/power/Max17048.h` |
| Max31341 | RTC | `chips/rtc/Max31341.h` |
| MAX44009 | Light sensor | `chips/light/MAX44009.h` |
| MB85RC | Memory | `chips/memory/MB85RC.h` |
| MCP23008 | IO expander | `chips/io_expander/MCP23008.h` |
| MCP23017 | IO expander | `chips/io_expander/MCP23017.h` |
| MCP2515 | Comms | `chips/comms/MCP2515.h` |
| MCP3422 | ADC/DAC | `chips/adc_dac/MCP3422.h` |
| MCP4725 | ADC/DAC | `chips/adc_dac/MCP4725.h` |
| MCP4728 | ADC/DAC | `chips/adc_dac/MCP4728.h` |
| MCP4XXX | ADC/DAC | `chips/adc_dac/MCP4XXX.h` |
| MCP4XXXParts | ADC/DAC | `chips/adc_dac/MCP4XXXParts.h` |
| MCP7940N | RTC | `chips/rtc/MCP7940N.h` |
| MCP9808 | Temperature sensor | `chips/temperature/MCP9808.h` |
| MFRC522 | RFID/NFC | `chips/rfid/MFRC522.h` |
| MLX90614 | Temperature sensor | `chips/temperature/MLX90614.h` |
| Mlx90632 | Temperature sensor | `chips/temperature/Mlx90632.h` |
| Mlx90640 | Temperature sensor | `chips/temperature/Mlx90640.h` |
| MMA8451Q | Accelerometer | `chips/accelerometer/MMA8451Q.h` |
| MPL115A2 | Pressure sensor | `chips/pressure/MPL115A2.h` |
| Mpl3115a2 | Pressure sensor | `chips/pressure/Mpl3115a2.h` |
| Mpr121 | Other | `chips/other/Mpr121.h` |
| MPU6050 | IMU | `chips/imu/MPU6050.h` |
| MPU9250 | IMU | `chips/imu/MPU9250.h` |
| MPU9255 | IMU | `chips/imu/MPU9255.h` |
| Ms5607 | Pressure sensor | `chips/pressure/Ms5607.h` |
| Ms5611 | Pressure sensor | `chips/pressure/Ms5611.h` |
| MX25L12845E | Memory | `chips/memory/MX25L12845E.h` |
| NEO6 | GNSS/GPS | `chips/gnss/NEO6.h` |
| NeoPixelRGBBase | LED driver | `chips/led/NeoPixelRGBBase.h` |
| NeoPixelRGBWBase | LED driver | `chips/led/NeoPixelRGBWBase.h` |
| PCA6408A | IO expander | `chips/io_expander/PCA6408A.h` |
| PCA6416A | IO expander | `chips/io_expander/PCA6416A.h` |
| PCA9536 | IO expander | `chips/io_expander/PCA9536.h` |
| PCA9539 | IO expander | `chips/io_expander/PCA9539.h` |
| PCA9541 | Other | `chips/other/PCA9541.h` |
| Pca9685 | LED driver | `chips/led/Pca9685.h` |
| PCD8544 | Display driver | `chips/display/PCD8544.h` |
| PCF2116 | Display driver | `chips/display/PCF2116.h` |
| PCF2119 | Display driver | `chips/display/PCF2119.h` |
| PCF85063A | RTC | `chips/rtc/PCF85063A.h` |
| PCF8523 | RTC | `chips/rtc/PCF8523.h` |
| PCF8563 | RTC | `chips/rtc/PCF8563.h` |
| PCF8566 | Display driver | `chips/display/PCF8566.h` |
| PCF8573 | RTC | `chips/rtc/PCF8573.h` |
| PCF8574 | IO expander | `chips/io_expander/PCF8574.h` |
| PCF8575 | IO expander | `chips/io_expander/PCF8575.h` |
| PCF8576 | Display driver | `chips/display/PCF8576.h` |
| PCF8577C | Display driver | `chips/display/PCF8577C.h` |
| PCF8578 | Display driver | `chips/display/PCF8578.h` |
| PCF8579 | Display driver | `chips/display/PCF8579.h` |
| PCF8591 | ADC/DAC | `chips/adc_dac/PCF8591.h` |
| Pn532 | RFID/NFC | `chips/rfid/Pn532.h` |
| QMI8658A | IMU | `chips/imu/QMI8658A.h` |
| RDA5807M | Comms | `chips/comms/RDA5807M.h` |
| RFM9x | Comms | `chips/comms/RFM9x.h` |
| Rrh46410 | Gas sensor | `chips/gas/Rrh46410.h` |
| Rrh62000 | Gas sensor | `chips/gas/Rrh62000.h` |
| SAA1064 | LED driver | `chips/led/SAA1064.h` |
| Scd30 | Gas sensor | `chips/gas/Scd30.h` |
| Scd40 | Gas sensor | `chips/gas/Scd40.h` |
| Scd41 | Gas sensor | `chips/gas/Scd41.h` |
| SD_SPI | Memory | `chips/memory/SD_SPI.h` |
| Sgp30 | Gas sensor | `chips/gas/Sgp30.h` |
| Sgp40 | Gas sensor | `chips/gas/Sgp40.h` |
| SH1106 | Display driver | `chips/display/SH1106.h` |
| SH1107 | Display driver | `chips/display/SH1107.h` |
| SHT31 | Humidity sensor | `chips/humidity/SHT31.h` |
| Shtc3 | Humidity sensor | `chips/humidity/Shtc3.h` |
| Si1132 | Light sensor | `chips/light/Si1132.h` |
| Si1133 | Light sensor | `chips/light/Si1133.h` |
| Si1145 | Light sensor | `chips/light/Si1145.h` |
| Si4703 | Comms | `chips/comms/Si4703.h` |
| Si7021 | Humidity sensor | `chips/humidity/Si7021.h` |
| SK6812RGBW | LED driver | `chips/led/SK6812RGBW.h` |
| Spl06 | Pressure sensor | `chips/pressure/Spl06.h` |
| Sps30 | Gas sensor | `chips/gas/Sps30.h` |
| SSD1305 | Display driver | `chips/display/SSD1305.h` |
| SSD1306 | Display driver | `chips/display/SSD1306.h` |
| SSD1309 | Display driver | `chips/display/SSD1309.h` |
| SSD1312 | Display driver | `chips/display/SSD1312.h` |
| SSD1315 | Display driver | `chips/display/SSD1315.h` |
| SSD1327 | Display driver | `chips/display/SSD1327.h` |
| St25dv | RFID/NFC | `chips/rfid/St25dv.h` |
| ST7032 | Display driver | `chips/display/ST7032.h` |
| ST7565 | Display driver | `chips/display/ST7565.h` |
| ST7735 | Display driver | `chips/display/ST7735.h` |
| STDS75 | Temperature sensor | `chips/temperature/STDS75.h` |
| SX1272 | Comms | `chips/comms/SX1272.h` |
| TCA9554 | IO expander | `chips/io_expander/TCA9554.h` |
| TEA5767 | Comms | `chips/comms/TEA5767.h` |
| TMC2130 | Motor driver | `chips/motor/TMC2130.h` |
| TMC2208 | Motor driver | `chips/motor/TMC2208.h` |
| TMC2209 | Motor driver | `chips/motor/TMC2209.h` |
| TMC5160 | Motor driver | `chips/motor/TMC5160.h` |
| TMP007 | Temperature sensor | `chips/temperature/TMP007.h` |
| TMP102 | Temperature sensor | `chips/temperature/TMP102.h` |
| TMP117 | Temperature sensor | `chips/temperature/TMP117.h` |
| TSL2561 | Light sensor | `chips/light/TSL2561.h` |
| Tsl2591 | Light sensor | `chips/light/Tsl2591.h` |
| UC1611s | Display driver | `chips/display/UC1611s.h` |
| UC1701 | Display driver | `chips/display/UC1701.h` |
| Vcnl4040 | Light sensor | `chips/light/Vcnl4040.h` |
| Vcnl4200 | Light sensor | `chips/light/Vcnl4200.h` |
| Veml6070 | Light sensor | `chips/light/Veml6070.h` |
| Veml6075 | Light sensor | `chips/light/Veml6075.h` |
| Veml7700 | Light sensor | `chips/light/Veml7700.h` |
| VL53L0X | Time-of-flight | `chips/tof/VL53L0X.h` |
| VL53L1X | Time-of-flight | `chips/tof/VL53L1X.h` |
| VL6180X | Time-of-flight | `chips/tof/VL6180X.h` |
| WS2812B | LED driver | `chips/led/WS2812B.h` |
| WS2814 | LED driver | `chips/led/WS2814.h` |

## Examples

Each chip ships three examples under `examples/<category>/`: `<Chip>_Minimal`, `<Chip>_Complete`, and `<Chip>_Demo` (in the Arduino IDE: File > Examples > Periph > <category>).

## Links

- [GitHub](https://github.com/tuhde/Periph)
