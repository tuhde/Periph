#include <I2CConnectionLinux.h>
#include <FXAS21002C.h>
#include <iostream>
#include <unistd.h>

int main() {
    I2CConnectionLinux conn(1, 0x20);
    FXAS21002CMinimal gyro(conn);

    while (true) {
        float x, y, z;
        gyro.gyro(x, y, z);  // Read angular rate, () -> (float, float, float) rad/s
        std::cout << "x=" << x << " y=" << y << " z=" << z << " rad/s" << std::endl;
        usleep(100000);
    }
    return 0;
}