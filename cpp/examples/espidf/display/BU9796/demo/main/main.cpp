#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "BU9796.h"

// Segment tester: lights every segment one by one (all SEG x COM, 100 ms
// each), flashes all pixels on and off, sweeps the contrast through EVR 0-31,
// steps through the 80/71/64/50 Hz frame rates, toggles line/frame inversion,
// prints REG1 and REG2 after each change and finishes with the display off.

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

    // --- Walk every segment ---
    // Each SEG x COM crossing is one bit of the 15-byte RAM; lighting them one
    // at a time shows which glass segment hangs on which driver pin.
    for (uint8_t seg = 0; seg < BU9796Full::SEGMENTS; seg++) {
        for (uint8_t com = 0; com < BU9796Full::COMMONS; com++) {
            lcd.setSegment(seg, com, true);                  // Set one segment, (seg 0–14, com 0–7, on) → bool
            vTaskDelay(pdMS_TO_TICKS(100));
            lcd.setSegment(seg, com, false);                 // Clear one segment, (seg 0–14, com 0–7, on) → bool
        }
    }
    printf("after walk       REG1=0x%02X REG2=0x%02X\n", lcd.readRegister(1), lcd.readRegister(2));  // Read register, (which 1–2) → int

    // --- All pixels on / off ---
    // APCTL overrides the RAM without touching it.
    lcd.allPixels(BU9796Full::PIXELS_ON);                    // All-pixel mode, (PIXELS_NORMAL/ON/OFF) → bool
    vTaskDelay(pdMS_TO_TICKS(1000));
    lcd.allPixels(BU9796Full::PIXELS_OFF);                   // All-pixel mode, (PIXELS_NORMAL/ON/OFF) → bool
    vTaskDelay(pdMS_TO_TICKS(1000));
    lcd.allPixels(BU9796Full::PIXELS_ON);                    // All-pixel mode, (PIXELS_NORMAL/ON/OFF) → bool
    printf("all pixels on    REG1=0x%02X REG2=0x%02X\n", lcd.readRegister(1), lcd.readRegister(2));

    // --- Contrast sweep ---
    // EVR 0 drives V0 = VLCD; each step lowers V0 towards 0.49 x VLCD.
    for (uint8_t evr = 0; evr < 32; evr++) {
        lcd.setContrast(evr);                                // Set EVR, (evr 0–31) → bool
        vTaskDelay(pdMS_TO_TICKS(100));
    }
    lcd.setContrast(0);                                      // Set EVR, (evr 0–31) → bool
    printf("contrast 0       REG1=0x%02X REG2=0x%02X\n", lcd.readRegister(1), lcd.readRegister(2));

    // --- Frame frequencies ---
    // Lower frame rates save power but may flicker.
    const uint16_t rates[4] = {80, 71, 64, 50};
    for (uint16_t hz : rates) {
        lcd.setFrameRate(hz);                                // Set frame frequency, (hz 80/71/64/50/233/197/160/122) → bool
        vTaskDelay(pdMS_TO_TICKS(1000));
        printf("%u Hz           REG1=0x%02X REG2=0x%02X\n", hz, lcd.readRegister(1), lcd.readRegister(2));
    }
    lcd.setFrameRate(80);                                    // Set frame frequency, (hz 80/71/64/50/233/197/160/122) → bool

    // --- Inversion mode ---
    lcd.setInversion(true);                                  // Set drive waveform, (line) → bool
    printf("line inversion   REG1=0x%02X REG2=0x%02X\n", lcd.readRegister(1), lcd.readRegister(2));
    vTaskDelay(pdMS_TO_TICKS(1000));
    lcd.setInversion(false);                                 // Set drive waveform, (line) → bool
    printf("frame inversion  REG1=0x%02X REG2=0x%02X\n", lcd.readRegister(1), lcd.readRegister(2));

    lcd.allPixels(BU9796Full::PIXELS_NORMAL);                // All-pixel mode, (PIXELS_NORMAL/ON/OFF) → bool
    lcd.displayOff();                                        // Display off, () → bool
    printf("display off      REG1=0x%02X REG2=0x%02X\n", lcd.readRegister(1), lcd.readRegister(2));
}
