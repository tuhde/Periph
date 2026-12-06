#include <stdio.h>
#include <stdint.h>
#include <math.h>
#include <map>
#include <vector>
#include "I2CConnectionMock.h"
#include "ITG3200.h"

static int passed = 0, failed = 0;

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

// Data byte of the most recent single-byte write to `r`; -1 if none.
static int lastWrite(const I2CConnectionMock& m, uint8_t r) {
    const std::vector<std::vector<uint8_t>>& log = m.writes();
    for (size_t i = log.size(); i-- > 0;) {
        if (log[i].size() == 2 && log[i][0] == r) return log[i][1];
    }
    return -1;
}

static void put16(I2CConnectionMock& c, uint8_t reg, int16_t v) {
    c.setRegister(reg, {(uint8_t)((uint16_t)v >> 8), (uint8_t)((uint16_t)v & 0xFF)});
}

static uint8_t lastStatus = 0;
static void onIrq(uint8_t status) { lastStatus = status; }

int main() {
    printf("=== ITG3200 C++ unit test ===\n");

    // --- init and readGyro ---
    {
        I2CConnectionMock c;
        ITG3200Minimal g(c);
        check_true(c.writes().empty(), "constructor makes no bus access");
        g.init();
        check_eq(lastWrite(c, 0x16), 0x18, "init DLPF_FS = 0x18");
        check_eq(lastWrite(c, 0x15), 7, "init SMPLRT_DIV = 7");
        check_eq(lastWrite(c, 0x3E), 0x01, "init PWR_MGM = 0x01");
        put16(c, 0x1D, 14375);
        put16(c, 0x1F, -14375);
        put16(c, 0x21, 0);
        float x, y, z;
        g.readGyro(x, y, z);
        check_close(x, 1000.0f, 0.01f, "readGyro X = +1000 deg/s");
        check_close(y, -1000.0f, 0.01f, "readGyro Y = -1000 deg/s");
        check_close(z, 0.0f, 0.01f, "readGyro Z = 0");
    }

    // --- Full: raw, temperature, readAll ---
    {
        I2CConnectionMock c;
        c.setRegister(0x00, {0x68});
        ITG3200Full f(c);
        f.init();
        put16(c, 0x1B, -13200);
        check_close(f.readTemperature(), 35.0f, 1e-4f, "temperature raw -13200 = 35 degC");
        put16(c, 0x1B, 280);
        check_close(f.readTemperature(), 35.0f + (280 + 13200) / 280.0f, 1e-3f, "temperature raw +280");
        put16(c, 0x1D, 1438);
        put16(c, 0x1F, 0);
        put16(c, 0x21, -1438);
        int16_t rx, ry, rz;
        f.readRaw(rx, ry, rz);
        check_true(rx == 1438 && ry == 0 && rz == -1438, "readRaw");
        float t, x, y, z;
        f.readAll(t, x, y, z);
        check_close(t, 35.0f + (280 + 13200) / 280.0f, 1e-3f, "readAll temperature");
        check_close(x, 1438 / 14.375f, 1e-3f, "readAll X");
        check_close(z, -1438 / 14.375f, 1e-3f, "readAll Z");
        check_eq(f.whoAmI(), 0x68, "whoAmI");
    }

    // --- sample rate and DLPF ---
    {
        I2CConnectionMock c;
        ITG3200Full f(c);
        f.init();
        check_close(f.getSampleRate(), 1000.0f, 1e-3f, "default sample rate 1 kHz");
        check_true(f.setSampleRate(100.0f), "setSampleRate(100)");
        check_eq(lastWrite(c, 0x15), 79, "SMPLRT_DIV = 79");
        check_close(f.getSampleRate(), 100.0f, 1e-3f, "getSampleRate 100");
        check_true(f.setDlpf(42), "setDlpf(42)");
        check_eq(lastWrite(c, 0x16), 0x1B, "DLPF_FS = 0x1B");
        check_eq(lastWrite(c, 0x15), 9, "divider recomputed to keep 100 Hz");
        check_true(f.setSampleRate(1000.0f), "setSampleRate(1000) at 1 kHz base");
        check_eq(lastWrite(c, 0x15), 0, "SMPLRT_DIV = 0");
        check_true(f.setDlpf(256), "setDlpf(256)");
        check_true(lastWrite(c, 0x16) == 0x18 && lastWrite(c, 0x15) == 7, "256 Hz keeps 1 kHz (div 7)");
        check_true(!f.setSampleRate(10.0f), "setSampleRate(10) unreachable at 8 kHz");
        check_true(!f.setDlpf(99), "setDlpf(99) rejected");
        f.setDlpf(5);
        check_eq(lastWrite(c, 0x16), 0x1E, "FS_SEL stays 3 at 5 Hz");
    }

    // --- PWR_MGM read-modify-write ---
    {
        I2CConnectionMock c;
        ITG3200Full f(c);
        f.init();
        check_true(f.setClockSource(3), "setClockSource(3)");
        check_eq(lastWrite(c, 0x3E), 0x03, "CLK_SEL = 3");
        f.setStandby(true, false, true);
        check_eq(lastWrite(c, 0x3E), 0x2B, "standby X and Z keeps CLK_SEL");
        f.sleep();
        check_eq(lastWrite(c, 0x3E), 0x6B, "sleep sets bit 6");
        f.wake();
        check_eq(lastWrite(c, 0x3E), 0x2B, "wake clears bit 6");
        f.setStandby(false, false, false);
        check_eq(lastWrite(c, 0x3E), 0x03, "standby cleared");
        check_true(!f.setClockSource(6), "setClockSource(6) rejected");
        c.clearWrites();
        f.reset();
        check_true(c.writes()[0].size() == 2 && c.writes()[0][0] == 0x3E && c.writes()[0][1] == 0x80, "reset writes H_RESET first");
        check_true(lastWrite(c, 0x16) == 0x18 && lastWrite(c, 0x15) == 7 && lastWrite(c, 0x3E) == 0x01, "reset re-applies the defaults");
    }

    // --- offset and calibration ---
    {
        I2CConnectionMock c;
        ITG3200Full f(c);
        f.init();
        f.setOffset(1.0f, 2.0f, -3.0f);
        float x, y, z;
        f.getOffset(x, y, z);
        check_true(x == 1.0f && y == 2.0f && z == -3.0f, "getOffset");
        put16(c, 0x1D, 0);
        put16(c, 0x1F, 0);
        put16(c, 0x21, 0);
        f.readGyro(x, y, z);
        check_true(x == -1.0f && y == -2.0f && z == 3.0f, "offset subtracted");
        put16(c, 0x1D, 144);
        put16(c, 0x1F, -72);
        put16(c, 0x21, 29);
        float ox, oy, oz;
        check_true(f.calibrate(3, ox, oy, oz), "calibrate");
        check_close(ox, 144 / 14.375f, 1e-3f, "calibrate X");
        check_close(oy, -72 / 14.375f, 1e-3f, "calibrate Y");
        check_close(oz, 29 / 14.375f, 1e-3f, "calibrate Z");
        f.readGyro(x, y, z);
        check_true(fabsf(x) < 1e-3f && fabsf(y) < 1e-3f && fabsf(z) < 1e-3f, "calibrated rate reads zero");
        int16_t rx, ry, rz;
        f.readRaw(rx, ry, rz);
        check_true(rx == 144 && ry == -72 && rz == 29, "readRaw ignores the offset");
        check_true(!f.calibrate(0, ox, oy, oz), "calibrate(0) rejected");
    }

    // --- interrupt ---
    {
        I2CConnectionMock c;
        ITG3200Full f(c);
        f.init();
        f.configureInterrupt(true, true, false, false);
        check_eq(lastWrite(c, 0x17), 0xC0, "ACTL | OPEN");
        f.configureInterrupt();
        check_eq(lastWrite(c, 0x17), 0x30, "defaults: latch + any-read clear");
        check_true(f.enableInterrupt(ITG3200Full::SOURCE_DATA_READY), "enable data ready");
        check_eq(lastWrite(c, 0x17), 0x31, "RAW_RDY_EN set, pin config kept");
        f.enableInterrupt(ITG3200Full::SOURCE_PLL_READY);
        check_eq(lastWrite(c, 0x17), 0x35, "ITG_RDY_EN set");
        f.disableInterrupt(ITG3200Full::SOURCE_DATA_READY);
        check_eq(lastWrite(c, 0x17), 0x34, "RAW_RDY_EN cleared");
        f.configureInterrupt(false, false, true, false);
        check_eq(lastWrite(c, 0x17), 0x24, "enable bits survive configureInterrupt");
        c.setRegister(0x1A, {0x05});
        check_eq(f.pollInterrupt(), 0x05, "pollInterrupt mask");
        c.setRegister(0x1A, {0x00});
        check_eq(f.pollInterrupt(), 0x00, "pollInterrupt clear");
        check_true(!f.enableInterrupt(0x02), "enableInterrupt rejects other bits");
        f.onInterrupt(onIrq);
        check_eq(lastWrite(c, 0x17), 0x35, "onInterrupt: push-pull, active high, latched, data ready (PLL enable kept)");
        f.offInterrupt();
        check_eq(lastWrite(c, 0x17) & 0x05, 0, "offInterrupt disables the sources");
    }

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
