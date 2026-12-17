// Every driver with an identity check must survive construction without a chip
// and report it through initialized(), not abort() or assert() (#967).
#include <math.h>
#include <stdio.h>
#include "RegisterConnection.h"
#include "ADXL345.h"
#include "ADXL362.h"
#include "APDS9960.h"
#include "Apds9930.h"
#include "AS5600.h"
#include "BMA150.h"
#include "BMA180.h"
#include "BMP085.h"
#include "ENS160.h"
#include "ES8311.h"
#include "ICM20948.h"
#include "LIS3DH.h"
#include "LPS28DFW.h"
#include "LSM303.h"
#include "LSM6DSL.h"
#include "MCP9808.h"
#include "MMA8451Q.h"
#include "MPU6050.h"
#include "MPU9250.h"
#include "MPU9255.h"
#include "QMI8658A.h"
#include "TMP117.h"
#include "VL53L0X.h"
#include "VL53L1X.h"
#include "23X1024.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char* label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else      { printf("FAIL %s\n", label); failed++; }
}

// No device on the bus: every transfer fails and reads are zero-filled.
struct Dead : RegisterConnection {
    void _write(const uint8_t*, size_t) override { _setOk(false); }
    void _read(uint8_t* b, size_t n) override { memset(b, 0, n); _setOk(false); }
    void _write_read(const uint8_t*, size_t, uint8_t* b, size_t n) override {
        memset(b, 0, n);
        _setOk(false);
    }
};

template <class T> void check_absent(const char* label) {
    Dead c;
    T driver(c);
    check_true(!driver.initialized(), label);
}

int main() {
    check_absent<ADXL345Full>("ADXL345");
    check_absent<ADXL362Full>("ADXL362");
    check_absent<APDS9960Full>("APDS9960");
    check_absent<APDS9930Full>("APDS9930");
    check_absent<AS5600Full>("AS5600");
    check_absent<BMA150Full>("BMA150");
    check_absent<BMA180Full>("BMA180");
    check_absent<BMP085Full>("BMP085");
    check_absent<ENS160Full>("ENS160");
    {
        // The ES8311 has no identity check; its init fails on an MCLK / fs pair without dividers.
        Dead c;
        ES8311Full driver(c, 1000, 48000);
        check_true(!driver.initialized(), "ES8311");
    }
    check_absent<ICM20948Full>("ICM20948");
    check_absent<LIS3DHFull>("LIS3DH");
    check_absent<LPS28DFWFull>("LPS28DFW");
    check_absent<LSM6DSLFull>("LSM6DSL");
    check_absent<MCP9808Full>("MCP9808");
    check_absent<MMA8451QFull>("MMA8451Q");
    check_absent<MPU6050Full>("MPU6050");
    {
        Dead bus, mag;
        MPU9250Full a(bus, mag);
        check_true(!a.initialized(), "MPU9250");
        MPU9255Full b(bus, mag);
        check_true(!b.initialized(), "MPU9255");
    }
    check_absent<QMI8658AFull>("QMI8658A");
    check_absent<TMP117Full>("TMP117");
    check_absent<VL53L0XFull>("VL53L0X");
    check_absent<VL53L1XFull>("VL53L1X");
    check_absent<SRAM23X1024Full>("23X1024");
    {
        Dead accel, mag;
        LSM303Full driver(accel, mag);
        check_true(!driver.initialized(), "LSM303");
    }

    // Measurement reads fail while uninitialized.
    {
        Dead c;
        TMP117Minimal t(c);
        check_true(isnan(t.readTemperature()), "TMP117_read_fails");
        MPU6050Minimal m(c);
        float x = 1, y = 1, z = 1;
        m.accel(x, y, z);
        check_true(isnan(x) && isnan(y) && isnan(z), "MPU6050_read_fails");
        ENS160Minimal e(c);
        uint8_t aqi; float tvoc, eco2;
        check_true(!e.read_air_quality(aqi, tvoc, eco2), "ENS160_read_fails");
        VL53L0XMinimal v(c);
        check_true(v.distance() == 0, "VL53L0X_read_fails");
    }

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
