// GENERATED from registry/chips.json by registry/scripts/generate.js - do not edit; run the script instead.
#pragma once
#ifdef __linux__  // host-only: the discovery tables are not part of the embedded builds
#include <cstddef>
#include <cstdint>

namespace periph {
namespace discovery {

struct IdProbe {
    uint32_t reg;
    uint8_t regBytes;
    uint8_t length;
    bool littleEndian;
    uint32_t mask;
    const uint32_t* expected;
    size_t nExpected;
};

struct ChipEntry {
    const char* id;
    const char* driver;  // nullptr when the chip has no driver in this library
    bool writeSensitive;
    bool aliased;
    const uint8_t* addresses;
    size_t nAddresses;
    const IdProbe* probe;  // nullptr when the chip has no identity register
};

static constexpr uint8_t kAddr_adxl345[] = {0x1D, 0x53};
static constexpr uint32_t kExp_adxl345[] = {0xE5};
static constexpr IdProbe kProbe_adxl345 = {0x00, 1, 1, false, 0xFF, kExp_adxl345, 1};
static constexpr uint8_t kAddr_bma150[] = {0x38};
static constexpr uint32_t kExp_bma150[] = {0x02};
static constexpr IdProbe kProbe_bma150 = {0x00, 1, 1, false, 0x07, kExp_bma150, 1};
static constexpr uint8_t kAddr_bma180[] = {0x40, 0x41};
static constexpr uint32_t kExp_bma180[] = {0x03};
static constexpr IdProbe kProbe_bma180 = {0x00, 1, 1, false, 0x07, kExp_bma180, 1};
static constexpr uint8_t kAddr_fxos8700[] = {0x1C, 0x1D, 0x1E, 0x1F};
static constexpr uint32_t kExp_fxos8700[] = {0xC7, 0xC4};
static constexpr IdProbe kProbe_fxos8700 = {0x0D, 1, 1, false, 0xFF, kExp_fxos8700, 2};
static constexpr uint8_t kAddr_lis3dh[] = {0x18, 0x19};
static constexpr uint32_t kExp_lis3dh[] = {0x33};
static constexpr IdProbe kProbe_lis3dh = {0x0F, 1, 1, false, 0xFF, kExp_lis3dh, 1};
static constexpr uint8_t kAddr_lsm303_accel[] = {0x19};
static constexpr uint8_t kAddr_lsm303_mag[] = {0x1E};
static constexpr uint32_t kExp_lsm303_mag[] = {0x483433};
static constexpr IdProbe kProbe_lsm303_mag = {0x0A, 1, 3, false, 0xFFFFFF, kExp_lsm303_mag, 1};
static constexpr uint8_t kAddr_mma8451q[] = {0x1C, 0x1D};
static constexpr uint32_t kExp_mma8451q[] = {0x1A};
static constexpr IdProbe kProbe_mma8451q = {0x0D, 1, 1, false, 0xFF, kExp_mma8451q, 1};
static constexpr uint8_t kAddr_ad5243[] = {0x2F};
static constexpr uint8_t kAddr_ad5248[] = {0x2C, 0x2D, 0x2E, 0x2F};
static constexpr uint8_t kAddr_ad5251[] = {0x2C, 0x2D, 0x2E, 0x2F};
static constexpr uint8_t kAddr_ad5252[] = {0x2C, 0x2D, 0x2E, 0x2F};
static constexpr uint8_t kAddr_ds3502[] = {0x28, 0x29, 0x2A, 0x2B};
static constexpr uint8_t kAddr_cat5171[] = {0x2C, 0x2D};
static constexpr uint8_t kAddr_ds1881[] = {0x28, 0x29, 0x2A, 0x2B, 0x2C, 0x2D, 0x2E, 0x2F};
static constexpr uint8_t kAddr_cs43l22[] = {0x4A, 0x4B};
static constexpr uint32_t kExp_cs43l22[] = {0xE0};
static constexpr IdProbe kProbe_cs43l22 = {0x01, 1, 1, false, 0xF8, kExp_cs43l22, 1};
static constexpr uint8_t kAddr_ads1013[] = {0x48, 0x49, 0x4A, 0x4B};
static constexpr uint8_t kAddr_ads1014[] = {0x48, 0x49, 0x4A, 0x4B};
static constexpr uint8_t kAddr_ads1015[] = {0x48, 0x49, 0x4A, 0x4B};
static constexpr uint8_t kAddr_ads1113[] = {0x48, 0x49, 0x4A, 0x4B};
static constexpr uint8_t kAddr_ads1114[] = {0x48, 0x49, 0x4A, 0x4B};
static constexpr uint8_t kAddr_ads1115[] = {0x48, 0x49, 0x4A, 0x4B};
static constexpr uint8_t kAddr_ads7828[] = {0x48, 0x49, 0x4A, 0x4B};
static constexpr uint8_t kAddr_mcp3422[] = {0x68, 0x69, 0x6A, 0x6B, 0x6C, 0x6D, 0x6E, 0x6F};
static constexpr uint8_t kAddr_mcp4725[] = {0x60, 0x61};
static constexpr uint8_t kAddr_mcp4728[] = {0x60, 0x61, 0x62, 0x63, 0x64, 0x65, 0x66, 0x67};
static constexpr uint8_t kAddr_mcp4531[] = {0x2E, 0x2F};
static constexpr uint8_t kAddr_mcp4532[] = {0x58, 0x59, 0x5A, 0x5B};
static constexpr uint8_t kAddr_mcp4551[] = {0x2E, 0x2F};
static constexpr uint8_t kAddr_mcp4552[] = {0x58, 0x59, 0x5A, 0x5B};
static constexpr uint8_t kAddr_mcp4631[] = {0x28, 0x29, 0x2A, 0x2B, 0x2C, 0x2D, 0x2E, 0x2F};
static constexpr uint8_t kAddr_mcp4632[] = {0x58, 0x59, 0x5A, 0x5B};
static constexpr uint8_t kAddr_mcp4651[] = {0x28, 0x29, 0x2A, 0x2B, 0x2C, 0x2D, 0x2E, 0x2F};
static constexpr uint8_t kAddr_mcp4652[] = {0x58, 0x59, 0x5A, 0x5B};
static constexpr uint8_t kAddr_mcp4541[] = {0x2E, 0x2F};
static constexpr uint8_t kAddr_mcp4542[] = {0x58, 0x59, 0x5A, 0x5B};
static constexpr uint8_t kAddr_mcp4561[] = {0x2E, 0x2F};
static constexpr uint8_t kAddr_mcp4562[] = {0x58, 0x59, 0x5A, 0x5B};
static constexpr uint8_t kAddr_mcp4641[] = {0x28, 0x29, 0x2A, 0x2B, 0x2C, 0x2D, 0x2E, 0x2F};
static constexpr uint8_t kAddr_mcp4642[] = {0x58, 0x59, 0x5A, 0x5B};
static constexpr uint8_t kAddr_mcp4661[] = {0x28, 0x29, 0x2A, 0x2B, 0x2C, 0x2D, 0x2E, 0x2F};
static constexpr uint8_t kAddr_mcp4662[] = {0x58, 0x59, 0x5A, 0x5B};
static constexpr uint8_t kAddr_pcf8591[] = {0x48, 0x49, 0x4A, 0x4B, 0x4C, 0x4D, 0x4E, 0x4F};
static constexpr uint8_t kAddr_es8311[] = {0x18, 0x19};
static constexpr uint8_t kAddr_rda5807m[] = {0x10};
static constexpr uint8_t kAddr_si4703[] = {0x10};
static constexpr uint8_t kAddr_bu9796[] = {0x3E};
static constexpr uint8_t kAddr_hd44780[] = {0x3C, 0x3D, 0x3E, 0x3F};
static constexpr uint8_t kAddr_pcf2116[] = {0x3A, 0x3B};
static constexpr uint8_t kAddr_pcf2119[] = {0x3A, 0x3B};
static constexpr uint8_t kAddr_pcf8566[] = {0x3E, 0x3F};
static constexpr uint8_t kAddr_pcf8576[] = {0x38, 0x39};
static constexpr uint8_t kAddr_pcf8577c[] = {0x3A};
static constexpr uint8_t kAddr_pcf8578[] = {0x3C, 0x3D};
static constexpr uint8_t kAddr_pcf8579[] = {0x3C, 0x3D};
static constexpr uint8_t kAddr_sh1106[] = {0x3C, 0x3D};
static constexpr uint8_t kAddr_sh1107[] = {0x3C, 0x3D};
static constexpr uint8_t kAddr_ssd1305[] = {0x3C, 0x3D};
static constexpr uint8_t kAddr_ssd1306[] = {0x3C, 0x3D};
static constexpr uint8_t kAddr_ssd1309[] = {0x3C, 0x3D};
static constexpr uint8_t kAddr_ssd1312[] = {0x3C, 0x3D};
static constexpr uint8_t kAddr_ssd1315[] = {0x3C, 0x3D};
static constexpr uint8_t kAddr_ssd1327[] = {0x3C, 0x3D};
static constexpr uint8_t kAddr_st7032[] = {0x3E};
static constexpr uint8_t kAddr_st7567[] = {0x3C, 0x3D, 0x3E, 0x3F};
static constexpr uint8_t kAddr_uc1611s[] = {0x38, 0x39, 0x3A, 0x3B, 0x3C, 0x3D, 0x3E, 0x3F};
static constexpr uint8_t kAddr_am2315[] = {0x5C};
static constexpr uint8_t kAddr_am2320[] = {0x5C};
static constexpr uint8_t kAddr_aht10[] = {0x38};
static constexpr uint8_t kAddr_aht20[] = {0x38};
static constexpr uint8_t kAddr_aht21[] = {0x38};
static constexpr uint8_t kAddr_bme280[] = {0x76, 0x77};
static constexpr uint32_t kExp_bme280[] = {0x60};
static constexpr IdProbe kProbe_bme280 = {0xD0, 1, 1, false, 0xFF, kExp_bme280, 1};
static constexpr uint8_t kAddr_bme680[] = {0x76, 0x77};
static constexpr uint32_t kExp_bme680[] = {0x61};
static constexpr IdProbe kProbe_bme680 = {0xD0, 1, 1, false, 0xFF, kExp_bme680, 1};
static constexpr uint8_t kAddr_ens160[] = {0x52, 0x53};
static constexpr uint32_t kExp_ens160[] = {0x0160};
static constexpr IdProbe kProbe_ens160 = {0x00, 1, 2, true, 0xFFFF, kExp_ens160, 1};
static constexpr uint8_t kAddr_neo_6[] = {0x42};
static constexpr uint8_t kAddr_itg3200[] = {0x68, 0x69};
static constexpr uint32_t kExp_itg3200[] = {0x68};
static constexpr IdProbe kProbe_itg3200 = {0x00, 1, 1, false, 0x7E, kExp_itg3200, 1};
static constexpr uint8_t kAddr_l3g4200d[] = {0x68, 0x69};
static constexpr uint32_t kExp_l3g4200d[] = {0xD3};
static constexpr IdProbe kProbe_l3g4200d = {0x0F, 1, 1, false, 0xFF, kExp_l3g4200d, 1};
static constexpr uint8_t kAddr_l3gd20h[] = {0x6A, 0x6B};
static constexpr uint32_t kExp_l3gd20h[] = {0xD4, 0xD7};
static constexpr IdProbe kProbe_l3gd20h = {0x0F, 1, 1, false, 0xFF, kExp_l3gd20h, 2};
static constexpr uint8_t kAddr_fxas21002c[] = {0x20, 0x21};
static constexpr uint32_t kExp_fxas21002c[] = {0xD7};
static constexpr IdProbe kProbe_fxas21002c = {0x0C, 1, 1, false, 0xFF, kExp_fxas21002c, 1};
static constexpr uint8_t kAddr_mpu6050[] = {0x68, 0x69};
static constexpr uint32_t kExp_mpu6050[] = {0x68};
static constexpr IdProbe kProbe_mpu6050 = {0x75, 1, 1, false, 0x7E, kExp_mpu6050, 1};
static constexpr uint8_t kAddr_bno055[] = {0x28, 0x29};
static constexpr uint32_t kExp_bno055[] = {0xA0};
static constexpr IdProbe kProbe_bno055 = {0x00, 1, 1, false, 0xFF, kExp_bno055, 1};
static constexpr uint8_t kAddr_icm20948[] = {0x68, 0x69};
static constexpr uint32_t kExp_icm20948[] = {0xEA};
static constexpr IdProbe kProbe_icm20948 = {0x00, 1, 1, false, 0xFF, kExp_icm20948, 1};
static constexpr uint8_t kAddr_qmi8658a[] = {0x6A, 0x6B};
static constexpr uint32_t kExp_qmi8658a[] = {0x05};
static constexpr IdProbe kProbe_qmi8658a = {0x00, 1, 1, false, 0xFF, kExp_qmi8658a, 1};
static constexpr uint8_t kAddr_lsm6dsl[] = {0x6A, 0x6B};
static constexpr uint32_t kExp_lsm6dsl[] = {0x6A};
static constexpr IdProbe kProbe_lsm6dsl = {0x0F, 1, 1, false, 0xFF, kExp_lsm6dsl, 1};
static constexpr uint8_t kAddr_mpu9250[] = {0x68, 0x69};
static constexpr uint32_t kExp_mpu9250[] = {0x71};
static constexpr IdProbe kProbe_mpu9250 = {0x75, 1, 1, false, 0xFF, kExp_mpu9250, 1};
static constexpr uint8_t kAddr_mpu9255[] = {0x68, 0x69};
static constexpr uint32_t kExp_mpu9255[] = {0x73};
static constexpr IdProbe kProbe_mpu9255 = {0x75, 1, 1, false, 0xFF, kExp_mpu9255, 1};
static constexpr uint8_t kAddr_mcp23008[] = {0x20, 0x21, 0x22, 0x23, 0x24, 0x25, 0x26, 0x27};
static constexpr uint8_t kAddr_mcp23017[] = {0x20, 0x21, 0x22, 0x23, 0x24, 0x25, 0x26, 0x27};
static constexpr uint8_t kAddr_pca6408a[] = {0x20, 0x21};
static constexpr uint8_t kAddr_tca9554[] = {0x20, 0x21, 0x22, 0x23, 0x24, 0x25, 0x26, 0x27};
static constexpr uint8_t kAddr_pca6416a[] = {0x20, 0x21};
static constexpr uint8_t kAddr_pca9536[] = {0x41};
static constexpr uint8_t kAddr_pca9539[] = {0x74, 0x75, 0x76, 0x77};
static constexpr uint8_t kAddr_pcf8574[] = {0x20, 0x21, 0x22, 0x23, 0x24, 0x25, 0x26, 0x27, 0x38, 0x39, 0x3A, 0x3B, 0x3C, 0x3D, 0x3E, 0x3F};
static constexpr uint8_t kAddr_pcf8575[] = {0x20, 0x21, 0x22, 0x23, 0x24, 0x25, 0x26, 0x27};
static constexpr uint8_t kAddr_apds_9930[] = {0x39};
static constexpr uint32_t kExp_apds_9930[] = {0x39};
static constexpr IdProbe kProbe_apds_9930 = {0x92, 1, 1, false, 0xFF, kExp_apds_9930, 1};
static constexpr uint8_t kAddr_apds9960[] = {0x39};
static constexpr uint32_t kExp_apds9960[] = {0xAB};
static constexpr IdProbe kProbe_apds9960 = {0x92, 1, 1, false, 0xFF, kExp_apds9960, 1};
static constexpr uint8_t kAddr_max44009[] = {0x4A, 0x4B};
static constexpr uint8_t kAddr_ak8975[] = {0x0C, 0x0D, 0x0E, 0x0F};
static constexpr uint32_t kExp_ak8975[] = {0x48};
static constexpr IdProbe kProbe_ak8975 = {0x00, 1, 1, false, 0xFF, kExp_ak8975, 1};
static constexpr uint8_t kAddr_as5600[] = {0x36};
static constexpr uint8_t kAddr_ist8310[] = {0x0C, 0x0D, 0x0E, 0x0F};
static constexpr uint32_t kExp_ist8310[] = {0x10};
static constexpr IdProbe kProbe_ist8310 = {0x00, 1, 1, false, 0xFF, kExp_ist8310, 1};
static constexpr uint8_t kAddr_mag3110[] = {0x0E};
static constexpr uint32_t kExp_mag3110[] = {0xC4};
static constexpr IdProbe kProbe_mag3110 = {0x07, 1, 1, false, 0xFF, kExp_mag3110, 1};
static constexpr uint8_t kAddr_hmc5883l[] = {0x1E};
static constexpr uint32_t kExp_hmc5883l[] = {0x483433};
static constexpr IdProbe kProbe_hmc5883l = {0x0A, 1, 3, false, 0xFFFFFF, kExp_hmc5883l, 1};
static constexpr uint8_t kAddr_24aa02uid[] = {0x50, 0x51, 0x52, 0x53, 0x54, 0x55, 0x56, 0x57};
static constexpr uint8_t kAddr_24aa025uid[] = {0x50, 0x51, 0x52, 0x53, 0x54, 0x55, 0x56, 0x57};
static constexpr uint8_t kAddr_47xxx[] = {0x50, 0x52, 0x54, 0x56};
static constexpr uint8_t kAddr_at24c02n[] = {0x50, 0x51, 0x52, 0x53, 0x54, 0x55, 0x56, 0x57};
static constexpr uint8_t kAddr_at24c64[] = {0x50, 0x51, 0x52, 0x53, 0x54, 0x55, 0x56, 0x57};
static constexpr uint8_t kAddr_cat24c512[] = {0x50, 0x51, 0x52, 0x53, 0x54, 0x55, 0x56, 0x57};
static constexpr uint8_t kAddr_mb85rc[] = {0x50, 0x51, 0x52, 0x53, 0x54, 0x55, 0x56, 0x57};
static constexpr uint8_t kAddr_drv2605[] = {0x5A};
static constexpr uint32_t kExp_drv2605[] = {0x60};
static constexpr IdProbe kProbe_drv2605 = {0x00, 1, 1, false, 0xE0, kExp_drv2605, 1};
static constexpr uint8_t kAddr_drv8830[] = {0x60, 0x61, 0x62, 0x63, 0x64, 0x65, 0x66, 0x67, 0x68};
static constexpr uint8_t kAddr_mpr121[] = {0x5A, 0x5B, 0x5C, 0x5D};
static constexpr uint8_t kAddr_pca9541[] = {0x70, 0x71, 0x72, 0x73, 0x74, 0x75, 0x76, 0x77};
static constexpr uint8_t kAddr_ade7953[] = {0x38};
static constexpr uint8_t kAddr_axp2101[] = {0x34};
static constexpr uint8_t kAddr_lc709203f[] = {0x0B};
static constexpr uint8_t kAddr_lm25066[] = {0x10, 0x11, 0x12, 0x13, 0x14, 0x15, 0x16, 0x17, 0x40, 0x41, 0x42, 0x43, 0x44, 0x45, 0x46, 0x47, 0x50, 0x51, 0x52, 0x53, 0x54, 0x55, 0x56, 0x57, 0x58, 0x59, 0x5A};
static constexpr uint32_t kExp_lm25066[] = {0x034E5343};
static constexpr IdProbe kProbe_lm25066 = {0x99, 1, 4, false, 0xFFFFFFFF, kExp_lm25066, 1};
static constexpr uint8_t kAddr_ina219[] = {0x40, 0x41, 0x42, 0x43, 0x44, 0x45, 0x46, 0x47, 0x48, 0x49, 0x4A, 0x4B, 0x4C, 0x4D, 0x4E, 0x4F};
static constexpr uint8_t kAddr_ina226[] = {0x40, 0x41, 0x42, 0x43, 0x44, 0x45, 0x46, 0x47, 0x48, 0x49, 0x4A, 0x4B, 0x4C, 0x4D, 0x4E, 0x4F};
static constexpr uint32_t kExp_ina226[] = {0x2260};
static constexpr IdProbe kProbe_ina226 = {0xFF, 1, 2, false, 0xFFFF, kExp_ina226, 1};
static constexpr uint8_t kAddr_ina260[] = {0x40, 0x41, 0x42, 0x43, 0x44, 0x45, 0x46, 0x47, 0x48, 0x49, 0x4A, 0x4B, 0x4C, 0x4D, 0x4E, 0x4F};
static constexpr uint32_t kExp_ina260[] = {0x2270};
static constexpr IdProbe kProbe_ina260 = {0xFF, 1, 2, false, 0xFFF0, kExp_ina260, 1};
static constexpr uint8_t kAddr_ina3221[] = {0x40, 0x41, 0x42, 0x43};
static constexpr uint32_t kExp_ina3221[] = {0x3220};
static constexpr IdProbe kProbe_ina3221 = {0xFF, 1, 2, false, 0xFFFF, kExp_ina3221, 1};
static constexpr uint8_t kAddr_bmp085[] = {0x77};
static constexpr uint32_t kExp_bmp085[] = {0x55};
static constexpr IdProbe kProbe_bmp085 = {0xD0, 1, 1, false, 0xFF, kExp_bmp085, 1};
static constexpr uint8_t kAddr_bmp180[] = {0x77};
static constexpr uint32_t kExp_bmp180[] = {0x55};
static constexpr IdProbe kProbe_bmp180 = {0xD0, 1, 1, false, 0xFF, kExp_bmp180, 1};
static constexpr uint8_t kAddr_bmp280[] = {0x76, 0x77};
static constexpr uint32_t kExp_bmp280[] = {0x58};
static constexpr IdProbe kProbe_bmp280 = {0xD0, 1, 1, false, 0xFF, kExp_bmp280, 1};
static constexpr uint8_t kAddr_bmp384[] = {0x76, 0x77};
static constexpr uint32_t kExp_bmp384[] = {0x50};
static constexpr IdProbe kProbe_bmp384 = {0x00, 1, 1, false, 0xFF, kExp_bmp384, 1};
static constexpr uint8_t kAddr_bmp581[] = {0x46, 0x47};
static constexpr uint32_t kExp_bmp581[] = {0x50};
static constexpr IdProbe kProbe_bmp581 = {0x01, 1, 1, false, 0xFF, kExp_bmp581, 1};
static constexpr uint8_t kAddr_mpl115a2[] = {0x60};
static constexpr uint8_t kAddr_lps22df[] = {0x5C, 0x5D};
static constexpr uint32_t kExp_lps22df[] = {0xB4};
static constexpr IdProbe kProbe_lps22df = {0x0F, 1, 1, false, 0xFF, kExp_lps22df, 1};
static constexpr uint8_t kAddr_lps28dfw[] = {0x5C, 0x5D};
static constexpr uint32_t kExp_lps28dfw[] = {0xB4};
static constexpr IdProbe kProbe_lps28dfw = {0x0F, 1, 1, false, 0xFF, kExp_lps28dfw, 1};
static constexpr uint8_t kAddr_lps33hw[] = {0x5C, 0x5D};
static constexpr uint32_t kExp_lps33hw[] = {0xB1};
static constexpr IdProbe kProbe_lps33hw = {0x0F, 1, 1, false, 0xFF, kExp_lps33hw, 1};
static constexpr uint8_t kAddr_mfrc522[] = {0x28, 0x29, 0x2A, 0x2B, 0x2C, 0x2D, 0x2E, 0x2F};
static constexpr uint32_t kExp_mfrc522[] = {0x91, 0x92};
static constexpr IdProbe kProbe_mfrc522 = {0x37, 1, 1, false, 0xFF, kExp_mfrc522, 2};
static constexpr uint8_t kAddr_ds3231[] = {0x68};
static constexpr uint8_t kAddr_pcf8523[] = {0x68};
static constexpr uint8_t kAddr_pcf85063a[] = {0x51};
static constexpr uint8_t kAddr_lm75b[] = {0x48, 0x49, 0x4A, 0x4B, 0x4C, 0x4D, 0x4E, 0x4F};
static constexpr uint8_t kAddr_mcp9808[] = {0x18, 0x19, 0x1A, 0x1B, 0x1C, 0x1D, 0x1E, 0x1F};
static constexpr uint32_t kExp_mcp9808[] = {0x0400};
static constexpr IdProbe kProbe_mcp9808 = {0x07, 1, 2, false, 0xFF00, kExp_mcp9808, 1};
static constexpr uint8_t kAddr_mlx90614[] = {0x5A};
static constexpr uint8_t kAddr_stds75[] = {0x48, 0x49, 0x4A, 0x4B, 0x4C, 0x4D, 0x4E, 0x4F};
static constexpr uint8_t kAddr_tmp007[] = {0x40, 0x41, 0x42, 0x43, 0x44, 0x45, 0x46, 0x47};
static constexpr uint32_t kExp_tmp007[] = {0x0078};
static constexpr IdProbe kProbe_tmp007 = {0x1F, 1, 2, false, 0xFFFF, kExp_tmp007, 1};
static constexpr uint8_t kAddr_tmp102[] = {0x48, 0x49, 0x4A, 0x4B};
static constexpr uint8_t kAddr_tmp117[] = {0x48, 0x49, 0x4A, 0x4B};
static constexpr uint32_t kExp_tmp117[] = {0x0117};
static constexpr IdProbe kProbe_tmp117 = {0x0F, 1, 2, false, 0x0FFF, kExp_tmp117, 1};
static constexpr uint8_t kAddr_vl53l0x[] = {0x29};
static constexpr uint32_t kExp_vl53l0x[] = {0xEE};
static constexpr IdProbe kProbe_vl53l0x = {0xC0, 1, 1, false, 0xFF, kExp_vl53l0x, 1};
static constexpr uint8_t kAddr_vl53l1x[] = {0x29};
static constexpr uint32_t kExp_vl53l1x[] = {0xEACC};
static constexpr IdProbe kProbe_vl53l1x = {0x10F, 2, 2, false, 0xFFFF, kExp_vl53l1x, 1};
static constexpr uint8_t kAddr_vl6180x[] = {0x29};
static constexpr uint32_t kExp_vl6180x[] = {0xB4};
static constexpr IdProbe kProbe_vl6180x = {0x00, 2, 1, false, 0xFF, kExp_vl6180x, 1};
static constexpr uint8_t kAddr_veml7700[] = {0x10};
static constexpr uint32_t kExp_veml7700[] = {0xC481};
static constexpr IdProbe kProbe_veml7700 = {0x07, 1, 2, true, 0xFFFF, kExp_veml7700, 1};
static constexpr uint8_t kAddr_mpl3115a2[] = {0x60};
static constexpr uint32_t kExp_mpl3115a2[] = {0xC4};
static constexpr IdProbe kProbe_mpl3115a2 = {0x0C, 1, 1, false, 0xFF, kExp_mpl3115a2, 1};
static constexpr uint8_t kAddr_sht31[] = {0x44, 0x45};
static constexpr uint8_t kAddr_shtc3[] = {0x70};
static constexpr uint32_t kExp_shtc3[] = {0x0807};
static constexpr IdProbe kProbe_shtc3 = {0xEFC8, 2, 2, false, 0x083F, kExp_shtc3, 1};
static constexpr uint8_t kAddr_tsl2561[] = {0x29, 0x39, 0x49};
static constexpr uint32_t kExp_tsl2561[] = {0x10};
static constexpr IdProbe kProbe_tsl2561 = {0x8A, 1, 1, false, 0xF0, kExp_tsl2561, 1};
static constexpr uint8_t kAddr_bq32000[] = {0x68};
static constexpr uint8_t kAddr_bme688[] = {0x76, 0x77};
static constexpr uint32_t kExp_bme688[] = {0x01};
static constexpr IdProbe kProbe_bme688 = {0xF0, 1, 1, false, 0xFF, kExp_bme688, 1};
static constexpr uint8_t kAddr_htu21df[] = {0x40};
static constexpr uint8_t kAddr_hdc1008[] = {0x40, 0x41, 0x42, 0x43};
static constexpr uint8_t kAddr_hdc1080[] = {0x40};
static constexpr uint32_t kExp_hdc1080[] = {0x1050};
static constexpr IdProbe kProbe_hdc1080 = {0xFF, 1, 2, false, 0xFFFF, kExp_hdc1080, 1};
static constexpr uint8_t kAddr_ht16k33[] = {0x70, 0x71, 0x72, 0x73, 0x74, 0x75, 0x76, 0x77};
static constexpr uint8_t kAddr_hs30xx[] = {0x44};
static constexpr uint8_t kAddr_hs40xx[] = {0x54};
static constexpr uint8_t kAddr_si7021[] = {0x40};
static constexpr uint32_t kExp_si7021[] = {0x15000000};
static constexpr IdProbe kProbe_si7021 = {0xFCC9, 2, 4, false, 0xFF000000, kExp_si7021, 1};
static constexpr uint8_t kAddr_lps22hb[] = {0x5C, 0x5D};
static constexpr uint32_t kExp_lps22hb[] = {0xB1};
static constexpr IdProbe kProbe_lps22hb = {0x0F, 1, 1, false, 0xFF, kExp_lps22hb, 1};
static constexpr uint8_t kAddr_saa1064[] = {0x38, 0x39, 0x3A, 0x3B};
static constexpr uint8_t kAddr_pcf8563[] = {0x51};
static constexpr uint8_t kAddr_mcp7940n[] = {0x6F};
static constexpr uint8_t kAddr_pcf8573[] = {0x68, 0x69, 0x6A, 0x6B};
static constexpr uint8_t kAddr_ltc4151[] = {0x67, 0x68, 0x69, 0x6A, 0x6B, 0x6C, 0x6D, 0x6E, 0x6F};
static constexpr uint8_t kAddr_max17048[] = {0x36};
static constexpr uint32_t kExp_max17048[] = {0x0010};
static constexpr IdProbe kProbe_max17048 = {0x08, 1, 2, false, 0xFFF0, kExp_max17048, 1};
static constexpr uint8_t kAddr_is31fl3731[] = {0x74, 0x75, 0x76, 0x77};
static constexpr uint8_t kAddr_as7262[] = {0x49};
static constexpr uint8_t kAddr_hts221[] = {0x5F};
static constexpr uint32_t kExp_hts221[] = {0xBC};
static constexpr IdProbe kProbe_hts221 = {0x0F, 1, 1, false, 0xFF, kExp_hts221, 1};
static constexpr uint8_t kAddr_htu31d[] = {0x40, 0x41};
static constexpr uint8_t kAddr_bh1750[] = {0x23, 0x5C};
static constexpr uint8_t kAddr_ms5607[] = {0x76, 0x77};
static constexpr uint8_t kAddr_ms5611[] = {0x76, 0x77};
static constexpr uint8_t kAddr_pca9685[] = {0x40, 0x41, 0x42, 0x43, 0x44, 0x45, 0x46, 0x47, 0x48, 0x49, 0x4A, 0x4B, 0x4C, 0x4D, 0x4E, 0x4F, 0x50, 0x51, 0x52, 0x53, 0x54, 0x55, 0x56, 0x57, 0x58, 0x59, 0x5A, 0x5B, 0x5C, 0x5D, 0x5E, 0x5F, 0x60, 0x61, 0x62, 0x63, 0x64, 0x65, 0x66, 0x67, 0x68, 0x69, 0x6A, 0x6B, 0x6C, 0x6D, 0x6E, 0x6F, 0x71, 0x72, 0x73, 0x74, 0x75, 0x76, 0x77};
static constexpr uint8_t kAddr_spl06[] = {0x76, 0x77};
static constexpr uint32_t kExp_spl06[] = {0x10};
static constexpr IdProbe kProbe_spl06 = {0x0D, 1, 1, false, 0xFF, kExp_spl06, 1};
static constexpr uint8_t kAddr_si1132[] = {0x60};
static constexpr uint32_t kExp_si1132[] = {0x32};
static constexpr IdProbe kProbe_si1132 = {0x00, 1, 1, false, 0xFF, kExp_si1132, 1};
static constexpr uint8_t kAddr_si1133[] = {0x52, 0x55};
static constexpr uint32_t kExp_si1133[] = {0x33};
static constexpr IdProbe kProbe_si1133 = {0x00, 1, 1, false, 0xFF, kExp_si1133, 1};
static constexpr uint8_t kAddr_si1145[] = {0x60};
static constexpr uint32_t kExp_si1145[] = {0x45, 0x46, 0x47};
static constexpr IdProbe kProbe_si1145 = {0x00, 1, 1, false, 0xFF, kExp_si1145, 3};
static constexpr uint8_t kAddr_tsl2591[] = {0x29};
static constexpr uint32_t kExp_tsl2591[] = {0x50};
static constexpr IdProbe kProbe_tsl2591 = {0xB2, 1, 1, false, 0xFF, kExp_tsl2591, 1};
static constexpr uint8_t kAddr_scd30[] = {0x61};
static constexpr uint8_t kAddr_rrh46410[] = {0x38};
static constexpr uint8_t kAddr_pn532[] = {0x24};
static constexpr uint8_t kAddr_st25dv[] = {0x57};
static constexpr uint32_t kExp_st25dv[] = {0x24, 0x26};
static constexpr IdProbe kProbe_st25dv = {0x17, 2, 1, false, 0xFF, kExp_st25dv, 2};
static constexpr uint8_t kAddr_apds9250[] = {0x52};
static constexpr uint32_t kExp_apds9250[] = {0xB0};
static constexpr IdProbe kProbe_apds9250 = {0x06, 1, 1, false, 0xF0, kExp_apds9250, 1};
static constexpr uint8_t kAddr_rrh62000[] = {0x69};
static constexpr uint8_t kAddr_ds1307[] = {0x68};
static constexpr uint8_t kAddr_scd40[] = {0x62};
static constexpr uint8_t kAddr_vcnl4200[] = {0x51};
static constexpr uint32_t kExp_vcnl4200[] = {0x1058};
static constexpr IdProbe kProbe_vcnl4200 = {0x0E, 1, 2, true, 0xF0FF, kExp_vcnl4200, 1};
static constexpr uint8_t kAddr_ds1371[] = {0x68};
static constexpr uint8_t kAddr_scd41[] = {0x62};
static constexpr uint8_t kAddr_max31341[] = {0x69};
static constexpr uint32_t kExp_max31341[] = {0x10};
static constexpr IdProbe kProbe_max31341 = {0x59, 1, 1, false, 0xF0, kExp_max31341, 1};
static constexpr uint8_t kAddr_veml6075[] = {0x10};
static constexpr uint32_t kExp_veml6075[] = {0x0026};
static constexpr IdProbe kProbe_veml6075 = {0x0C, 1, 2, true, 0x0FFF, kExp_veml6075, 1};
static constexpr uint8_t kAddr_sgp40[] = {0x59};
static constexpr uint8_t kAddr_isl29125[] = {0x44};
static constexpr uint32_t kExp_isl29125[] = {0x7D};
static constexpr IdProbe kProbe_isl29125 = {0x00, 1, 1, false, 0xFF, kExp_isl29125, 1};
static constexpr uint8_t kAddr_ccs811[] = {0x5A, 0x5B};
static constexpr uint32_t kExp_ccs811[] = {0x81};
static constexpr IdProbe kProbe_ccs811 = {0x20, 1, 1, false, 0xFF, kExp_ccs811, 1};
static constexpr uint8_t kAddr_vcnl4040[] = {0x60};
static constexpr uint32_t kExp_vcnl4040[] = {0x0186};
static constexpr IdProbe kProbe_vcnl4040 = {0x0C, 1, 2, true, 0xFFFF, kExp_vcnl4040, 1};
static constexpr uint8_t kAddr_veml6070[] = {0x38, 0x39};
static constexpr uint8_t kAddr_sgp30[] = {0x58};
static constexpr uint8_t kAddr_sps30[] = {0x69};
static constexpr uint8_t kAddr_mlx90632[] = {0x3A, 0x3B};
static constexpr uint8_t kAddr_mlx90640[] = {0x33};
static constexpr uint8_t kAddr_tea5767[] = {0x60};

static constexpr ChipEntry kChips[] = {
    {"adxl345", "adxl345", false, false, kAddr_adxl345, 2, &kProbe_adxl345},
    {"bma150", "bma150", false, false, kAddr_bma150, 1, &kProbe_bma150},
    {"bma180", "bma180", false, false, kAddr_bma180, 2, &kProbe_bma180},
    {"fxos8700", "fxos8700", false, false, kAddr_fxos8700, 4, &kProbe_fxos8700},
    {"lis3dh", "lis3dh", false, false, kAddr_lis3dh, 2, &kProbe_lis3dh},
    {"lsm303-accel", "lsm303", false, false, kAddr_lsm303_accel, 1, nullptr},
    {"lsm303-mag", "lsm303", false, false, kAddr_lsm303_mag, 1, &kProbe_lsm303_mag},
    {"mma8451q", "mma8451q", false, false, kAddr_mma8451q, 2, &kProbe_mma8451q},
    {"ad5243", "ad5243", true, false, kAddr_ad5243, 1, nullptr},
    {"ad5248", "ad5248", true, false, kAddr_ad5248, 4, nullptr},
    {"ad5251", "ad5251", true, false, kAddr_ad5251, 4, nullptr},
    {"ad5252", "ad5252", true, false, kAddr_ad5252, 4, nullptr},
    {"ds3502", "ds3502", false, false, kAddr_ds3502, 4, nullptr},
    {"cat5171", "cat5171", true, false, kAddr_cat5171, 2, nullptr},
    {"ds1881", "ds1881", true, false, kAddr_ds1881, 8, nullptr},
    {"cs43l22", "cs43l22", false, false, kAddr_cs43l22, 2, &kProbe_cs43l22},
    {"ads1013", "ads1013", false, false, kAddr_ads1013, 4, nullptr},
    {"ads1014", "ads1014", false, false, kAddr_ads1014, 4, nullptr},
    {"ads1015", nullptr, false, false, kAddr_ads1015, 4, nullptr},
    {"ads1113", "ads1113", false, false, kAddr_ads1113, 4, nullptr},
    {"ads1114", "ads1114", false, false, kAddr_ads1114, 4, nullptr},
    {"ads1115", "ads1115", false, false, kAddr_ads1115, 4, nullptr},
    {"ads7828", "ads7828", true, false, kAddr_ads7828, 4, nullptr},
    {"mcp3422", "mcp3422", true, false, kAddr_mcp3422, 8, nullptr},
    {"mcp4725", "mcp4725", true, false, kAddr_mcp4725, 2, nullptr},
    {"mcp4728", "mcp4728", true, false, kAddr_mcp4728, 8, nullptr},
    {"mcp4531", "mcp4xxx", true, false, kAddr_mcp4531, 2, nullptr},
    {"mcp4532", "mcp4xxx", true, false, kAddr_mcp4532, 4, nullptr},
    {"mcp4551", "mcp4xxx", true, false, kAddr_mcp4551, 2, nullptr},
    {"mcp4552", "mcp4xxx", true, false, kAddr_mcp4552, 4, nullptr},
    {"mcp4631", "mcp4xxx", true, false, kAddr_mcp4631, 8, nullptr},
    {"mcp4632", "mcp4xxx", true, false, kAddr_mcp4632, 4, nullptr},
    {"mcp4651", "mcp4xxx", true, false, kAddr_mcp4651, 8, nullptr},
    {"mcp4652", "mcp4xxx", true, false, kAddr_mcp4652, 4, nullptr},
    {"mcp4541", "mcp4xxx", true, false, kAddr_mcp4541, 2, nullptr},
    {"mcp4542", "mcp4xxx", true, false, kAddr_mcp4542, 4, nullptr},
    {"mcp4561", "mcp4xxx", true, false, kAddr_mcp4561, 2, nullptr},
    {"mcp4562", "mcp4xxx", true, false, kAddr_mcp4562, 4, nullptr},
    {"mcp4641", "mcp4xxx", true, false, kAddr_mcp4641, 8, nullptr},
    {"mcp4642", "mcp4xxx", true, false, kAddr_mcp4642, 4, nullptr},
    {"mcp4661", "mcp4xxx", true, false, kAddr_mcp4661, 8, nullptr},
    {"mcp4662", "mcp4xxx", true, false, kAddr_mcp4662, 4, nullptr},
    {"pcf8591", "pcf8591", true, false, kAddr_pcf8591, 8, nullptr},
    {"es8311", "es8311", false, false, kAddr_es8311, 2, nullptr},
    {"rda5807m", "rda5807m", true, false, kAddr_rda5807m, 1, nullptr},
    {"si4703", "si4703", true, false, kAddr_si4703, 1, nullptr},
    {"bu9796", "bu9796", true, false, kAddr_bu9796, 1, nullptr},
    {"hd44780", "hd44780", true, false, kAddr_hd44780, 4, nullptr},
    {"pcf2116", "pcf2116", true, false, kAddr_pcf2116, 2, nullptr},
    {"pcf2119", "pcf2119", true, false, kAddr_pcf2119, 2, nullptr},
    {"pcf8566", "pcf8566", true, false, kAddr_pcf8566, 2, nullptr},
    {"pcf8576", "pcf8576", true, false, kAddr_pcf8576, 2, nullptr},
    {"pcf8577c", "pcf8577c", true, false, kAddr_pcf8577c, 1, nullptr},
    {"pcf8578", "pcf8578", true, false, kAddr_pcf8578, 2, nullptr},
    {"pcf8579", "pcf8579", true, false, kAddr_pcf8579, 2, nullptr},
    {"sh1106", "sh1106", true, false, kAddr_sh1106, 2, nullptr},
    {"sh1107", "sh1107", true, false, kAddr_sh1107, 2, nullptr},
    {"ssd1305", "ssd1305", true, false, kAddr_ssd1305, 2, nullptr},
    {"ssd1306", "ssd1306", true, false, kAddr_ssd1306, 2, nullptr},
    {"ssd1309", "ssd1309", true, false, kAddr_ssd1309, 2, nullptr},
    {"ssd1312", "ssd1312", true, false, kAddr_ssd1312, 2, nullptr},
    {"ssd1315", "ssd1315", true, false, kAddr_ssd1315, 2, nullptr},
    {"ssd1327", nullptr, true, false, kAddr_ssd1327, 2, nullptr},
    {"st7032", "st7032", true, false, kAddr_st7032, 1, nullptr},
    {"st7567", "st7565", true, false, kAddr_st7567, 4, nullptr},
    {"uc1611s", "uc1611s", true, false, kAddr_uc1611s, 8, nullptr},
    {"am2315", "am2315", true, false, kAddr_am2315, 1, nullptr},
    {"am2320", "am2320", true, false, kAddr_am2320, 1, nullptr},
    {"aht10", "aht10", true, false, kAddr_aht10, 1, nullptr},
    {"aht20", "aht20", true, false, kAddr_aht20, 1, nullptr},
    {"aht21", "aht21", true, false, kAddr_aht21, 1, nullptr},
    {"bme280", "bme280", false, false, kAddr_bme280, 2, &kProbe_bme280},
    {"bme680", "bme680", false, false, kAddr_bme680, 2, &kProbe_bme680},
    {"ens160", "ens160", false, false, kAddr_ens160, 2, &kProbe_ens160},
    {"neo-6", "neo-6", true, false, kAddr_neo_6, 1, nullptr},
    {"itg3200", "itg3200", false, false, kAddr_itg3200, 2, &kProbe_itg3200},
    {"l3g4200d", "l3g4200d", false, false, kAddr_l3g4200d, 2, &kProbe_l3g4200d},
    {"l3gd20h", "l3gd20h", false, false, kAddr_l3gd20h, 2, &kProbe_l3gd20h},
    {"fxas21002c", "fxas21002c", false, false, kAddr_fxas21002c, 2, &kProbe_fxas21002c},
    {"mpu6050", "mpu6050", false, false, kAddr_mpu6050, 2, &kProbe_mpu6050},
    {"bno055", "bno055", false, false, kAddr_bno055, 2, &kProbe_bno055},
    {"icm20948", "icm20948", false, false, kAddr_icm20948, 2, &kProbe_icm20948},
    {"qmi8658a", "qmi8658a", false, false, kAddr_qmi8658a, 2, &kProbe_qmi8658a},
    {"lsm6dsl", "lsm6dsl", false, false, kAddr_lsm6dsl, 2, &kProbe_lsm6dsl},
    {"mpu9250", "mpu9250", false, false, kAddr_mpu9250, 2, &kProbe_mpu9250},
    {"mpu9255", "mpu9255", false, false, kAddr_mpu9255, 2, &kProbe_mpu9255},
    {"mcp23008", "mcp23008", false, false, kAddr_mcp23008, 8, nullptr},
    {"mcp23017", "mcp23017", false, false, kAddr_mcp23017, 8, nullptr},
    {"pca6408a", "pca6408a", false, false, kAddr_pca6408a, 2, nullptr},
    {"tca9554", "tca9554", false, false, kAddr_tca9554, 8, nullptr},
    {"pca6416a", "pca6416a", false, false, kAddr_pca6416a, 2, nullptr},
    {"pca9536", "pca9536", false, false, kAddr_pca9536, 1, nullptr},
    {"pca9539", "pca9539", false, false, kAddr_pca9539, 4, nullptr},
    {"pcf8574", "pcf8574", true, false, kAddr_pcf8574, 16, nullptr},
    {"pcf8575", "pcf8575", true, false, kAddr_pcf8575, 8, nullptr},
    {"apds-9930", "apds-9930", false, false, kAddr_apds_9930, 1, &kProbe_apds_9930},
    {"apds9960", "apds9960", false, false, kAddr_apds9960, 1, &kProbe_apds9960},
    {"max44009", "max44009", false, false, kAddr_max44009, 2, nullptr},
    {"ak8975", "ak8975", false, false, kAddr_ak8975, 4, &kProbe_ak8975},
    {"as5600", "as5600", false, false, kAddr_as5600, 1, nullptr},
    {"ist8310", "ist8310", false, false, kAddr_ist8310, 4, &kProbe_ist8310},
    {"mag3110", "mag3110", false, false, kAddr_mag3110, 1, &kProbe_mag3110},
    {"hmc5883l", "hmc5883l", false, false, kAddr_hmc5883l, 1, &kProbe_hmc5883l},
    {"24aa02uid", "24aa02uid", false, true, kAddr_24aa02uid, 8, nullptr},
    {"24aa025uid", nullptr, false, false, kAddr_24aa025uid, 8, nullptr},
    {"47xxx", "47xxx", false, false, kAddr_47xxx, 4, nullptr},
    {"at24c02n", "at24c02n", false, false, kAddr_at24c02n, 8, nullptr},
    {"at24c64", "at24c64", false, false, kAddr_at24c64, 8, nullptr},
    {"cat24c512", "cat24c512", false, false, kAddr_cat24c512, 8, nullptr},
    {"mb85rc", "mb85rc", false, false, kAddr_mb85rc, 8, nullptr},
    {"drv2605", "drv2605", false, false, kAddr_drv2605, 1, &kProbe_drv2605},
    {"drv8830", "drv8830", false, false, kAddr_drv8830, 9, nullptr},
    {"mpr121", "mpr121", false, false, kAddr_mpr121, 4, nullptr},
    {"pca9541", "pca9541", false, false, kAddr_pca9541, 8, nullptr},
    {"ade7953", "ade7953", true, false, kAddr_ade7953, 1, nullptr},
    {"axp2101", "axp2101", false, false, kAddr_axp2101, 1, nullptr},
    {"lc709203f", "lc709203f", false, false, kAddr_lc709203f, 1, nullptr},
    {"lm25066", "lm25066", false, false, kAddr_lm25066, 27, &kProbe_lm25066},
    {"ina219", "ina219", false, false, kAddr_ina219, 16, nullptr},
    {"ina226", "ina226", false, false, kAddr_ina226, 16, &kProbe_ina226},
    {"ina260", "ina260", false, false, kAddr_ina260, 16, &kProbe_ina260},
    {"ina3221", "ina3221", false, false, kAddr_ina3221, 4, &kProbe_ina3221},
    {"bmp085", "bmp085", false, false, kAddr_bmp085, 1, &kProbe_bmp085},
    {"bmp180", "bmp180", false, false, kAddr_bmp180, 1, &kProbe_bmp180},
    {"bmp280", "bmp280", false, false, kAddr_bmp280, 2, &kProbe_bmp280},
    {"bmp384", "bmp384", false, false, kAddr_bmp384, 2, &kProbe_bmp384},
    {"bmp581", "bmp581", false, false, kAddr_bmp581, 2, &kProbe_bmp581},
    {"mpl115a2", "mpl115a2", false, false, kAddr_mpl115a2, 1, nullptr},
    {"lps22df", "lps22df", false, false, kAddr_lps22df, 2, &kProbe_lps22df},
    {"lps28dfw", "lps28dfw", false, false, kAddr_lps28dfw, 2, &kProbe_lps28dfw},
    {"lps33hw", "lps33hw", false, false, kAddr_lps33hw, 2, &kProbe_lps33hw},
    {"mfrc522", "mfrc522", false, false, kAddr_mfrc522, 8, &kProbe_mfrc522},
    {"ds3231", "ds3231", false, false, kAddr_ds3231, 1, nullptr},
    {"pcf8523", "pcf8523", false, false, kAddr_pcf8523, 1, nullptr},
    {"pcf85063a", "pcf85063a", false, false, kAddr_pcf85063a, 1, nullptr},
    {"lm75b", "lm75b", false, false, kAddr_lm75b, 8, nullptr},
    {"mcp9808", "mcp9808", false, false, kAddr_mcp9808, 8, &kProbe_mcp9808},
    {"mlx90614", "mlx90614", true, false, kAddr_mlx90614, 1, nullptr},
    {"stds75", "stds75", false, false, kAddr_stds75, 8, nullptr},
    {"tmp007", "tmp007", false, false, kAddr_tmp007, 8, &kProbe_tmp007},
    {"tmp102", "tmp102", false, false, kAddr_tmp102, 4, nullptr},
    {"tmp117", "tmp117", false, false, kAddr_tmp117, 4, &kProbe_tmp117},
    {"vl53l0x", "vl53l0x", false, false, kAddr_vl53l0x, 1, &kProbe_vl53l0x},
    {"vl53l1x", "vl53l1x", false, false, kAddr_vl53l1x, 1, &kProbe_vl53l1x},
    {"vl6180x", "vl6180x", false, false, kAddr_vl6180x, 1, &kProbe_vl6180x},
    {"veml7700", "veml7700", false, false, kAddr_veml7700, 1, &kProbe_veml7700},
    {"mpl3115a2", "mpl3115a2", false, false, kAddr_mpl3115a2, 1, &kProbe_mpl3115a2},
    {"sht31", "sht31", true, false, kAddr_sht31, 2, nullptr},
    {"shtc3", "shtc3", true, false, kAddr_shtc3, 1, &kProbe_shtc3},
    {"tsl2561", "tsl2561", false, false, kAddr_tsl2561, 3, &kProbe_tsl2561},
    {"bq32000", "bq32000", false, false, kAddr_bq32000, 1, nullptr},
    {"bme688", "bme688", false, false, kAddr_bme688, 2, &kProbe_bme688},
    {"htu21df", "htu21df", false, false, kAddr_htu21df, 1, nullptr},
    {"hdc1008", "hdc1008", false, false, kAddr_hdc1008, 4, nullptr},
    {"hdc1080", "hdc1080", false, false, kAddr_hdc1080, 1, &kProbe_hdc1080},
    {"ht16k33", "ht16k33", true, false, kAddr_ht16k33, 8, nullptr},
    {"hs30xx", "hs30xx", true, false, kAddr_hs30xx, 1, nullptr},
    {"hs40xx", "hs40xx", true, false, kAddr_hs40xx, 1, nullptr},
    {"si7021", "si7021", true, false, kAddr_si7021, 1, &kProbe_si7021},
    {"lps22hb", "lps22hb", false, false, kAddr_lps22hb, 2, &kProbe_lps22hb},
    {"saa1064", "saa1064", true, false, kAddr_saa1064, 4, nullptr},
    {"pcf8563", "pcf8563", false, false, kAddr_pcf8563, 1, nullptr},
    {"mcp7940n", "mcp7940n", false, false, kAddr_mcp7940n, 1, nullptr},
    {"pcf8573", "pcf8573", true, false, kAddr_pcf8573, 4, nullptr},
    {"ltc4151", "ltc4151", false, false, kAddr_ltc4151, 9, nullptr},
    {"max17048", "max17048", false, false, kAddr_max17048, 1, &kProbe_max17048},
    {"is31fl3731", "is31fl3731", false, false, kAddr_is31fl3731, 4, nullptr},
    {"as7262", "as7262", true, false, kAddr_as7262, 1, nullptr},
    {"hts221", "hts221", false, false, kAddr_hts221, 1, &kProbe_hts221},
    {"htu31d", "htu31d", true, false, kAddr_htu31d, 2, nullptr},
    {"bh1750", "bh1750", true, false, kAddr_bh1750, 2, nullptr},
    {"ms5607", "ms5607", true, false, kAddr_ms5607, 2, nullptr},
    {"ms5611", "ms5611", true, false, kAddr_ms5611, 2, nullptr},
    {"pca9685", "pca9685", false, false, kAddr_pca9685, 55, nullptr},
    {"spl06", "spl06", false, false, kAddr_spl06, 2, &kProbe_spl06},
    {"si1132", "si1132", false, false, kAddr_si1132, 1, &kProbe_si1132},
    {"si1133", "si1133", false, false, kAddr_si1133, 2, &kProbe_si1133},
    {"si1145", "si1145", false, false, kAddr_si1145, 1, &kProbe_si1145},
    {"tsl2591", "tsl2591", true, false, kAddr_tsl2591, 1, &kProbe_tsl2591},
    {"scd30", "scd30", true, false, kAddr_scd30, 1, nullptr},
    {"rrh46410", "rrh46410", true, false, kAddr_rrh46410, 1, nullptr},
    {"pn532", "pn532", true, false, kAddr_pn532, 1, nullptr},
    {"st25dv", "st25dv", false, false, kAddr_st25dv, 1, &kProbe_st25dv},
    {"apds9250", "apds9250", false, false, kAddr_apds9250, 1, &kProbe_apds9250},
    {"rrh62000", "rrh62000", true, false, kAddr_rrh62000, 1, nullptr},
    {"ds1307", "ds1307", false, false, kAddr_ds1307, 1, nullptr},
    {"scd40", "scd40", true, false, kAddr_scd40, 1, nullptr},
    {"vcnl4200", "vcnl4200", false, false, kAddr_vcnl4200, 1, &kProbe_vcnl4200},
    {"ds1371", "ds1371", false, false, kAddr_ds1371, 1, nullptr},
    {"scd41", "scd41", true, false, kAddr_scd41, 1, nullptr},
    {"max31341", "max31341", false, false, kAddr_max31341, 1, &kProbe_max31341},
    {"veml6075", "veml6075", false, false, kAddr_veml6075, 1, &kProbe_veml6075},
    {"sgp40", "sgp40", true, false, kAddr_sgp40, 1, nullptr},
    {"isl29125", "isl29125", false, false, kAddr_isl29125, 1, &kProbe_isl29125},
    {"ccs811", "ccs811", false, false, kAddr_ccs811, 2, &kProbe_ccs811},
    {"vcnl4040", "vcnl4040", false, false, kAddr_vcnl4040, 1, &kProbe_vcnl4040},
    {"veml6070", "veml6070", true, false, kAddr_veml6070, 2, nullptr},
    {"sgp30", "sgp30", true, false, kAddr_sgp30, 1, nullptr},
    {"sps30", "sps30", true, false, kAddr_sps30, 1, nullptr},
    {"mlx90632", "mlx90632", false, false, kAddr_mlx90632, 2, nullptr},
    {"mlx90640", "mlx90640", false, false, kAddr_mlx90640, 1, nullptr},
    {"tea5767", "tea5767", true, false, kAddr_tea5767, 1, nullptr},
};
static constexpr size_t kChipCount = 202;

}  // namespace discovery
}  // namespace periph
#endif  // __linux__
