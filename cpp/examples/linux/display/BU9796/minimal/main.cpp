#include <cstdio>
#include <unistd.h>
#include "I2CConnectionLinux.h"
#include "BU9796.h"

int main() {
    I2CConnectionLinux connection(1, BU9796Minimal::I2C_ADDRESS);

    BU9796Minimal lcd(connection);                           // Create BU9796 driver, (connection)
    lcd.init();                                              // Run start sequence, () → bool

    for (uint8_t seg = 0; seg < BU9796Minimal::SEGMENTS; seg++) {
        lcd.setSegment(seg, 0, true);                        // Set one segment, (seg 0–14, com 0–7, on) → bool
        printf("segment %u on\n", seg);
        usleep((200) * 1000);
    }
    lcd.clear();                                             // Clear all segments, () → bool
    return 0;
}
