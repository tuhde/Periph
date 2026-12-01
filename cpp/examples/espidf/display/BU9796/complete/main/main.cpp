#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "BU9796.h"

extern "C" void app_main(void) {
    i2c_master_bus_config_t bus_cfg = {};
    bus_cfg.i2c_port = I2C_NUM_0;
    bus_cfg.sda_io_num = static_cast<gpio_num_t>(21);
    bus_cfg.scl_io_num = static_cast<gpio_num_t>(22);
    bus_cfg.clk_source = I2C_CLK_SRC_DEFAULT;
    bus_cfg.glitch_ignore_cnt = 7;
    bus_cfg.flags.enable_internal_pullup = true;
    i2c_master_bus_handle_t bus;
    i2c_new_master_bus(&bus_cfg, &bus);

    i2c_device_config_t dev_cfg = {};
    dev_cfg.dev_addr_length = I2C_ADDR_BIT_LEN_7;
    dev_cfg.device_address = BU9796Minimal::I2C_ADDRESS;
    dev_cfg.scl_speed_hz = 100000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);

    BU9796Full lcd(connection);                              // Create BU9796 Full driver, (connection)
    lcd.init();                                              // Run start sequence, () → bool
                                                             // reset, 80 Hz, EVR 0, 1/8 duty, RAM cleared, display on

    lcd.setSegment(3, 5);                                    // Set one segment, (seg 0–14, com 0–7, on) → bool
                                                             // updates the shadow RAM and writes that column
    printf("pixel 3/5: %d\n", lcd.getPixel(3, 5));           // Read shadow pixel, (seg 0–14, com 0–7) → bool
                                                             // no bus access
    const uint8_t raw[3] = {0xFF, 0x81, 0x42};
    lcd.writeRaw(0, raw, sizeof(raw));                       // Write display data, (address 0–14, data, len) → bool
                                                             // bit n = COMn; also copied into the shadow RAM
    lcd.update();                                            // Write whole shadow RAM, () → bool
                                                             // one transaction of 15 bytes
    lcd.clear();                                             // Clear all segments, () → bool
    lcd.setContrast(10);                                     // Set EVR, (evr 0–31) → bool
                                                             // V0 = 0.75 × VLCD at EVR 10
    lcd.setDuty(true);                                       // Set duty, (duty8) → bool
                                                             // true = 1/8 duty + 1/4 bias, false = 1/4 duty + 1/3 bias
    lcd.setFrameRate(71);                                    // Set frame frequency, (hz 80/71/64/50/233/197/160/122) → bool
                                                             // DISCTL plus the MODESET 200 Hz-mode bit
    lcd.setInversion(true);                                  // Set drive waveform, (line) → bool
                                                             // true = line inversion, false = frame inversion
    lcd.allPixels(BU9796Full::PIXELS_ON);                    // All-pixel mode, (PIXELS_NORMAL/ON/OFF) → bool
    lcd.allPixels(BU9796Full::PIXELS_NORMAL);                // All-pixel mode, (PIXELS_NORMAL/ON/OFF) → bool
                                                             // back to showing the RAM
    printf("REG1: 0x%02X\n", lcd.readRegister(1));           // Read register, (which 1–2) → int, -1 on error
    printf("REG2: 0x%02X\n", lcd.readRegister(2));           // Read register, (which 1–2) → int, -1 on error
                                                             // REG2 bit 2 = display on
    lcd.softwareReset();                                     // Software reset, () → bool
                                                             // display off, defaults restored, RAM kept
    lcd.update();                                            // Write whole shadow RAM, () → bool
    lcd.displayOn();                                         // Display on, () → bool
                                                             // waits two frames before returning
    lcd.displayOff();                                        // Display off, () → bool
    printf("done\n");
}
