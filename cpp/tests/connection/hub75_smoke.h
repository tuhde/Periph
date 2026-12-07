#pragma once
// Shared hardware smoke test for the HUB75 connections. Runs without a panel:
// it checks that the engine starts, swaps buffers and releases its resources,
// and compares the measured buffer-swap period with the computed refresh rate.
#include <stdlib.h>
#include "HUB75Connection.h"

typedef void (*Hub75Report)(const char* label, bool ok);
typedef uint64_t (*Hub75Clock)();  // microseconds

template <typename Conn>
void hub75Smoke(const HUB75Pins& pins, Hub75Report report, Hub75Clock nowUs) {
    HUB75PanelConfig config;  // one 64x32 panel
    {
        Conn conn(pins);
        report("start", conn.start(config) && conn.valid());

        uint8_t* frame = (uint8_t*)malloc(conn.frameBytes());
        report("frame_buffer", frame != nullptr);
        if (!frame) return;
        for (size_t i = 0; i < conn.frameBytes(); i++) frame[i] = (uint8_t)(i % 256);
        conn.writeFrame(frame, conn.frameBytes());
        report("write_frame", conn.ok());
        conn.waitFrame();
        report("wait_frame", conn.ok());

        // Swapping right after a swap takes one whole refresh.
        conn.clear();
        conn.waitFrame();
        const uint64_t begin = nowUs();
        for (int i = 0; i < 20; i++) {
            conn.clear();
            conn.waitFrame();
        }
        const float measured = 20e6f / (float)(nowUs() - begin);
        const float expected = conn.refreshHz();
        report("refresh_rate_within_10_percent",
               measured > 0.9f * expected && measured < 1.1f * expected);

        conn.writeFrame(frame, conn.frameBytes() - 1);
        report("wrong_size_rejected", !conn.ok());
        conn.setBrightness(32);
        conn.setBrightness(255);
        report("set_brightness", conn.ok());
        conn.disable();
        conn.writeFrame(frame, conn.frameBytes());
        conn.enable();
        report("disable_enable", conn.ok());
        uint8_t byte;
        conn.read(&byte, 1);
        report("read_unsupported", !conn.ok());
        conn.close();
        conn.writeFrame(frame, conn.frameBytes());
        report("closed_rejects_write", !conn.ok());
        free(frame);
    }
    // close() must have released pins, peripherals and memory.
    for (int i = 0; i < 3; i++) {
        Conn again(pins);
        report("restart", again.start(config));
    }
    {
        Conn bad(pins);
        HUB75PanelConfig invalid;
        invalid.height = 48;
        report("invalid_config_rejected", !bad.start(invalid) && !bad.valid());
    }
}
