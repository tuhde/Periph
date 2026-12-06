#include <stdio.h>
#include <stdint.h>
#include <math.h>
#include <vector>
#include "I2CConnectionMock.h"
#include "FXAS21002C.h"

static int passed = 0, failed = 0;
static const float K = 3.14159265358979f / 180.0f;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

static void check_close(float got, float expected, float tolerance, const char *label) {
    if (fabsf(got - expected) <= tolerance) { printf("PASS %s\n", label); passed++; }
    else { printf("FAIL %s (got %f, expected %f)\n", label, got, expected); failed++; }
}

static void check_eq(int got, int expected, const char *label) {
    if (got == expected) { printf("PASS %s\n", label); passed++; }
    else { printf("FAIL %s (got 0x%X, expected 0x%X)\n", label, got, expected); failed++; }
}

static uint8_t reg(const I2CConnectionMock& m, uint8_t r) {
    std::map<uint16_t, uint8_t>::const_iterator it = m.registers().find(r);
    return it != m.registers().end() ? it->second : 0xEE;
}

// Data bytes of every single-byte write to `r`, in order.
static std::vector<uint8_t> writesTo(const I2CConnectionMock& m, uint8_t r) {
    std::vector<uint8_t> out;
    const std::vector<std::vector<uint8_t>>& log = m.writes();
    for (size_t i = 0; i < log.size(); i++) {
        if (log[i].size() == 2 && log[i][0] == r) out.push_back(log[i][1]);
    }
    return out;
}

static uint8_t lastInterruptStatus = 0;
static void onIrq(uint8_t status) { lastInterruptStatus = status; }

int main() {
    printf("=== FXAS21002C C++ unit test ===\n");

    // --- Minimal init and gyro ---
    {
        I2CConnectionMock c;
        c.setRegister(0x0C, {0xD7});
        FXAS21002CMinimal g(c);
        check_true(g.found(), "found()");
        check_eq(reg(c, 0x0D), 0x03, "CTRL_REG0 default");
        check_eq(reg(c, 0x13), 0x0E, "CTRL_REG1 active");
        std::vector<uint8_t> w1 = writesTo(c, 0x13);
        check_true(w1.size() >= 2 && w1[0] == 0x0C && w1.back() == 0x0E, "CTRL_REG1 standby then active");
        c.setRegister(0x01, {0x01, 0x00, 0x00, 0x00, 0xFF, 0x00});  // 256, 0, -256
        float x, y, z;
        g.gyro(x, y, z);
        float exp = 256 * 7.8125e-3f * K;
        check_close(x, exp, 1e-5f, "gyro x");
        check_close(y, 0.0f, 1e-6f, "gyro y");
        check_close(z, -exp, 1e-5f, "gyro z");
    }

    // --- Wrong WHO_AM_I ---
    {
        I2CConnectionMock c;
        c.setRegister(0x0C, {0xD4});
        FXAS21002CMinimal g(c);
        check_true(!g.found(), "wrong WHO_AM_I not found");
        check_true(writesTo(c, 0x13).empty(), "nothing configured on wrong WHO_AM_I");
    }

    // --- configure, conversions ---
    {
        I2CConnectionMock c;
        c.setRegister(0x0C, {0xD7});
        FXAS21002CFull g(c);
        c.clearWrites();
        check_true(g.configure(200.0f, 500, 1, true), "configure ok");
        check_eq(reg(c, 0x0D), 0x42, "CTRL_REG0 = BW1 | FS500");
        check_eq(reg(c, 0x15) & 0x01, 1, "FS_DOUBLE set");
        check_eq(reg(c, 0x13), 0x0A | 0x02, "CTRL_REG1 DR=200 Hz, active");
        std::vector<uint8_t> w1 = writesTo(c, 0x13);
        check_true(!w1.empty() && (w1[0] & 0x03) == 0 && (w1.back() & 0x03) == 0x02, "standby around configure");

        c.setRegister(0x01, {0x00, 0x64, 0x00, 0x00, 0x00, 0x00});
        int16_t rx, ry, rz;
        g.gyroRaw(rx, ry, rz);
        check_eq(rx, 100, "gyroRaw x");
        float dx, dy, dz;
        g.gyroDps(dx, dy, dz);
        check_close(dx, 100 * 31.25e-3f, 1e-4f, "gyroDps with FS_DOUBLE");

        check_true(!g.configure(100.5f, 250, 0, false), "bad odr rejected");
        check_true(!g.configure(100.0f, 300, 0, false), "bad full scale rejected");
        check_true(!g.configure(100.0f, 250, 3, false), "bad bandwidth rejected");
    }

    // --- modes, status, reset ---
    {
        I2CConnectionMock c;
        c.setRegister(0x0C, {0xD7});
        FXAS21002CFull g(c);
        g.setMode(FXAS21002CFull::MODE_STANDBY);
        check_eq(reg(c, 0x13) & 0x03, 0, "standby");
        g.setMode(FXAS21002CFull::MODE_READY);
        check_eq(reg(c, 0x13) & 0x03, 1, "ready");
        g.setMode(FXAS21002CFull::MODE_ACTIVE);
        check_eq(reg(c, 0x13) & 0x03, 2, "active");
        check_true(!g.setMode(7), "invalid mode rejected");

        c.setRegister(0x12, {0xE2});
        check_eq(g.temperature(), -30, "temperature");
        c.setRegister(0x07, {0x08});
        check_true(g.dataReady(), "dataReady true");
        check_eq(g.readStatus(), 0x08, "readStatus");
        c.setRegister(0x07, {0x07});
        check_true(!g.dataReady(), "dataReady false");
        check_eq(g.whoAmI(), 0xD7, "whoAmI");

        c.clearWrites();
        c.failNextWrites(1, 0);
        g.reset();
        std::vector<uint8_t> w1 = writesTo(c, 0x13);
        check_true(!w1.empty() && w1[0] == 0x40, "reset writes RST");
        check_eq(reg(c, 0x13), 0x0C, "reset leaves standby");
        check_eq(reg(c, 0x0D), 0x03, "reset restores CTRL_REG0");
    }

    // --- high-pass, FIFO, wrap ---
    {
        I2CConnectionMock c;
        c.setRegister(0x0C, {0xD7});
        FXAS21002CFull g(c);
        g.setHighPass(true, 2);
        check_eq(reg(c, 0x0D) & 0x1C, 0x14, "HPF enabled, SEL 2");
        check_eq(reg(c, 0x0D) & 0x03, 0x03, "FS preserved");
        g.setHighPass(false, 0);
        check_eq(reg(c, 0x0D) & 0x1C, 0, "HPF disabled");
        check_true(!g.setHighPass(true, 4), "bad cutoff rejected");

        g.setFifo(FXAS21002CFull::FIFO_CIRCULAR, 10);
        check_eq(reg(c, 0x09), 0x4A, "F_SETUP circular wm10");
        g.setFifo(FXAS21002CFull::FIFO_STOP, 32);
        check_eq(reg(c, 0x09), 0xA0, "F_SETUP stop wm32");
        g.setFifo(FXAS21002CFull::FIFO_OFF, 0);
        check_eq(reg(c, 0x09), 0x00, "F_SETUP off");
        check_true(!g.setFifo(9, 0), "bad fifo mode rejected");
        check_true(!g.setFifo(FXAS21002CFull::FIFO_CIRCULAR, 33), "bad watermark rejected");

        c.setRegister(0x08, {0xC3});
        check_eq(g.fifoCount(), 3, "fifoCount masks flags");
        c.setRegister(0x08, {0x02});
        c.setRegister(0x01, {0x00, 0x10, 0x00, 0x20, 0x00, 0x30});
        float buf[3 * 4];
        size_t n = g.readFifo(buf, 4);
        check_eq((int)n, 2, "readFifo count");
        check_close(buf[2], 0x30 * 7.8125e-3f * K, 1e-5f, "readFifo sample z");
        c.setRegister(0x08, {0x20});
        check_eq((int)g.readFifo(buf, 4), 4, "readFifo capped to capacity");

        g.setWrapToOne(true);
        check_eq(reg(c, 0x15) & 0x08, 0x08, "WRAPTOONE on");
        g.setWrapToOne(false);
        check_eq(reg(c, 0x15) & 0x08, 0, "WRAPTOONE off");
    }

    // --- rate threshold ---
    {
        I2CConnectionMock c;
        c.setRegister(0x0C, {0xD7});
        FXAS21002CFull g(c);
        g.setRateThreshold(100.0f, 0x05, 5, true, true);  // x and z
        check_eq(reg(c, 0x0E), 0x08 | 0x05, "RT_CFG");
        check_eq(reg(c, 0x10), 0x80 | 49, "RT_THS");
        check_eq(reg(c, 0x11), 5, "RT_COUNT");
        g.setRateThreshold(100000.0f, 7, 1, false, false);
        check_eq(reg(c, 0x10), 127, "RT_THS clamped");
        c.setRegister(0x0F, {0x6A});
        check_eq(g.readRateThreshold(), 0x6A, "readRateThreshold");
    }

    // --- interrupts ---
    {
        I2CConnectionMock c;
        c.setRegister(0x0C, {0xD7});
        FXAS21002CFull g(c);
        g.setInterruptPin(true, true);
        check_eq(reg(c, 0x14) & 0x03, 0x03, "IPOL | PP_OD");
        check_true(g.enableInterrupt(FXAS21002CFull::SOURCE_DATA_READY, 1), "enable DRDY INT1");
        check_eq(reg(c, 0x14) & 0x0C, 0x0C, "DRDY enabled and routed to INT1");
        g.enableInterrupt(FXAS21002CFull::SOURCE_RATE_THRESHOLD, 2);
        check_eq(reg(c, 0x14) & 0x30, 0x10, "RT enabled, routed to INT2");
        g.enableInterrupt(FXAS21002CFull::SOURCE_FIFO, 1);
        check_eq(reg(c, 0x14) & 0xC0, 0xC0, "FIFO enabled and routed to INT1");
        check_eq(reg(c, 0x14) & 0x03, 0x03, "polarity preserved");
        g.disableInterrupt(FXAS21002CFull::SOURCE_DATA_READY);
        check_eq(reg(c, 0x14) & 0x04, 0, "DRDY disabled");
        check_true(!g.enableInterrupt(FXAS21002CFull::SOURCE_FIFO, 3), "bad pin rejected");
        check_true(!g.enableInterrupt(0x03, 1), "multi-bit source rejected");
        c.setRegister(0x0B, {0x0F});
        check_eq(g.pollInterrupt(), 0x07, "pollInterrupt masks BOOTEND");
        g.onInterrupt(onIrq, 1);  // no INT pin on the mock: must not crash
        g.offInterrupt();
        check_true(lastInterruptStatus == 0, "no callback without INT pin");
    }

    // --- self-test ---
    {
        I2CConnectionMock c;
        c.setRegister(0x0C, {0xD7});
        FXAS21002CFull g(c);
        c.setRegister(0x01, {0x00, 0x10, 0x00, 0x20, 0x00, 0x30});
        int16_t dx, dy, dz;
        g.selfTest(dx, dy, dz);
        check_eq(reg(c, 0x13), 0x0E, "selfTest restores active");
        check_eq(reg(c, 0x0D), 0x03, "selfTest restores CTRL_REG0");
        bool sawSt = false;
        std::vector<uint8_t> w1 = writesTo(c, 0x13);
        for (size_t i = 0; i < w1.size(); i++) if (w1[i] & 0x20) sawSt = true;
        check_true(sawSt, "selfTest sets ST");
    }

    printf("\n=== DONE: %d passed, %d failed ===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
