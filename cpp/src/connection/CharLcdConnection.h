#pragma once
#include <stdint.h>
#include <stddef.h>

#ifdef __linux__
#include <unistd.h>
#elif defined(__ZEPHYR__)
#include <zephyr/kernel.h>
#elif defined(ESP_PLATFORM)
#include <freertos/FreeRTOS.h>
#include <freertos/task.h>
#include <esp_rom_sys.h>
#elif __has_include(<stm32f4xx_hal.h>)
#include <stm32f4xx_hal.h>
#elif __has_include(<pico/time.h>)
#include <pico/time.h>
#else
#include <Arduino.h>
#endif

/** @brief Link to an HD44780-style character LCD controller (write-only).
 *
 *  A CharLcdConnection delivers one instruction byte or one data byte (selected by RS) to the
 *  controller and owns everything link-specific: nibble splitting, E strobes, I2C control
 *  bytes, the interface-width reset sequence and the backlight line. It does not wait for the
 *  controller to execute; that is the chip driver's job.
 */
class CharLcdConnection {
public:
    virtual ~CharLcdConnection() = default;

    /** @brief Send one instruction or data byte; does not wait for execution.
     *  @param value The byte.
     *  @param rs    false = instruction, true = data.
     */
    virtual void write(uint8_t value, bool rs) = 0;

    /** @brief Power-up wait and interface-width synchronisation, called once before Function Set. */
    virtual void reset_interface() { delay_ms(50); }

    /** @brief Width of the controller interface, 4 or 8 (the Function Set DL bit). */
    virtual uint8_t interface_bits() const { return 8; }

    /** @brief Switch the backlight; ignored where there is no backlight line. */
    virtual void set_backlight(bool on) { (void)on; }

    /** @brief True if the link can switch a backlight. */
    virtual bool has_backlight() const { return false; }

    /** @brief Block for at least @p us microseconds. */
    virtual void delay_us(uint32_t us) {
#ifdef __linux__
        usleep(us);
#elif defined(__ZEPHYR__)
        k_usleep(us);
#elif defined(ESP_PLATFORM)
        esp_rom_delay_us(us);
#elif __has_include(<stm32f4xx_hal.h>)
        // HAL_Delay() is millisecond-granular: busy-wait on the DWT cycle counter.
        if (!(CoreDebug->DEMCR & CoreDebug_DEMCR_TRCENA_Msk) || !(DWT->CTRL & DWT_CTRL_CYCCNTENA_Msk)) {
            CoreDebug->DEMCR |= CoreDebug_DEMCR_TRCENA_Msk;
            DWT->CYCCNT = 0;
            DWT->CTRL |= DWT_CTRL_CYCCNTENA_Msk;
        }
        uint32_t cycles = (SystemCoreClock / 1000000U) * us;
        uint32_t start = DWT->CYCCNT;
        while ((DWT->CYCCNT - start) < cycles) {}
#elif __has_include(<pico/time.h>)
        sleep_us(us);
#else
        delayMicroseconds(us);
#endif
    }

    /** @brief Block for at least @p ms milliseconds. */
    virtual void delay_ms(uint32_t ms) {
#ifdef __linux__
        usleep(ms * 1000);
#elif defined(__ZEPHYR__)
        k_msleep(ms);
#elif defined(ESP_PLATFORM)
        vTaskDelay(pdMS_TO_TICKS(ms) + 1);   // +1: the first tick may be partial
#elif __has_include(<stm32f4xx_hal.h>)
        HAL_Delay(ms);
#elif __has_include(<pico/time.h>)
        sleep_ms(ms);
#else
        delay(ms);
#endif
    }

    /** @brief Release what the connection itself created; injected connections and pins stay open. */
    virtual void close() {}
};

/** @brief Common part of the two 4-bit links: the "Initializing by Instruction" sequence. */
class CharLcd4BitConnection : public CharLcdConnection {
public:
    uint8_t interface_bits() const override { return 4; }

    /** @brief Wait 50 ms, then strobe 0x3, 0x3, 0x3, 0x2 to switch the controller to 4-bit mode. */
    void reset_interface() override {
        _idle();
        delay_ms(50);
        _strobe(0x3);
        delay_ms(5);
        _strobe(0x3);
        delay_us(150);
        _strobe(0x3);
        delay_us(150);
        _strobe(0x2);
        delay_us(150);
    }

protected:
    /** @brief E low, R/W low, backlight as last set. */
    virtual void _idle() = 0;
    /** @brief One E pulse with RS low and @p nibble on D4..D7. */
    virtual void _strobe(uint8_t nibble) = 0;
};
