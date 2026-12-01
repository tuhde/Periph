#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "BU9796.h"

#define I2C_NODE DT_NODELABEL(i2c0)

// Segment tester: lights every segment one by one (all SEG x COM, 100 ms
// each), flashes all pixels on and off, sweeps the contrast through EVR 0-31,
// steps through the 80/71/64/50 Hz frame rates, toggles line/frame inversion,
// prints REG1 and REG2 after each change and finishes with the display off.

int main(void) {
    const struct device *i2c_dev = DEVICE_DT_GET(I2C_NODE);
    I2CConnectionZephyr connection(i2c_dev, BU9796Minimal::I2C_ADDRESS);

    BU9796Full lcd(connection);                              // Create BU9796 Full driver, (connection)
    lcd.init();                                              // Run start sequence, () → bool

    // --- Walk every segment ---
    // Each SEG x COM crossing is one bit of the 15-byte RAM; lighting them one
    // at a time shows which glass segment hangs on which driver pin.
    for (uint8_t seg = 0; seg < BU9796Full::SEGMENTS; seg++) {
        for (uint8_t com = 0; com < BU9796Full::COMMONS; com++) {
            lcd.setSegment(seg, com, true);                  // Set one segment, (seg 0–14, com 0–7, on) → bool
            k_sleep(K_MSEC(100));
            lcd.setSegment(seg, com, false);                 // Clear one segment, (seg 0–14, com 0–7, on) → bool
        }
    }
    printk("after walk       REG1=0x%02X REG2=0x%02X\n", lcd.readRegister(1), lcd.readRegister(2));  // Read register, (which 1–2) → int

    // --- All pixels on / off ---
    // APCTL overrides the RAM without touching it.
    lcd.allPixels(BU9796Full::PIXELS_ON);                    // All-pixel mode, (PIXELS_NORMAL/ON/OFF) → bool
    k_sleep(K_MSEC(1000));
    lcd.allPixels(BU9796Full::PIXELS_OFF);                   // All-pixel mode, (PIXELS_NORMAL/ON/OFF) → bool
    k_sleep(K_MSEC(1000));
    lcd.allPixels(BU9796Full::PIXELS_ON);                    // All-pixel mode, (PIXELS_NORMAL/ON/OFF) → bool
    printk("all pixels on    REG1=0x%02X REG2=0x%02X\n", lcd.readRegister(1), lcd.readRegister(2));

    // --- Contrast sweep ---
    // EVR 0 drives V0 = VLCD; each step lowers V0 towards 0.49 x VLCD.
    for (uint8_t evr = 0; evr < 32; evr++) {
        lcd.setContrast(evr);                                // Set EVR, (evr 0–31) → bool
        k_sleep(K_MSEC(100));
    }
    lcd.setContrast(0);                                      // Set EVR, (evr 0–31) → bool
    printk("contrast 0       REG1=0x%02X REG2=0x%02X\n", lcd.readRegister(1), lcd.readRegister(2));

    // --- Frame frequencies ---
    // Lower frame rates save power but may flicker.
    const uint16_t rates[4] = {80, 71, 64, 50};
    for (uint16_t hz : rates) {
        lcd.setFrameRate(hz);                                // Set frame frequency, (hz 80/71/64/50/233/197/160/122) → bool
        k_sleep(K_MSEC(1000));
        printk("%u Hz           REG1=0x%02X REG2=0x%02X\n", hz, lcd.readRegister(1), lcd.readRegister(2));
    }
    lcd.setFrameRate(80);                                    // Set frame frequency, (hz 80/71/64/50/233/197/160/122) → bool

    // --- Inversion mode ---
    lcd.setInversion(true);                                  // Set drive waveform, (line) → bool
    printk("line inversion   REG1=0x%02X REG2=0x%02X\n", lcd.readRegister(1), lcd.readRegister(2));
    k_sleep(K_MSEC(1000));
    lcd.setInversion(false);                                 // Set drive waveform, (line) → bool
    printk("frame inversion  REG1=0x%02X REG2=0x%02X\n", lcd.readRegister(1), lcd.readRegister(2));

    lcd.allPixels(BU9796Full::PIXELS_NORMAL);                // All-pixel mode, (PIXELS_NORMAL/ON/OFF) → bool
    lcd.displayOff();                                        // Display off, () → bool
    printk("display off      REG1=0x%02X REG2=0x%02X\n", lcd.readRegister(1), lcd.readRegister(2));
    return 0;
}
