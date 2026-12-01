cmake_minimum_required(VERSION 3.13)
include($ENV{PICO_SDK_PATH}/pico_sdk_init.cmake)

project(veml6075_complete_picosdk C CXX ASM)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

pico_sdk_init()

set(CPP_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../../../../..)

add_executable(veml6075_complete_picosdk
    src/main.cpp
    ${CPP_DIR}/src/chips/light/Veml6075.cpp
)

target_include_directories(veml6075_complete_picosdk PRIVATE
    ${CPP_DIR}/src/connection
    ${CPP_DIR}/src/chips/light
)

target_link_libraries(veml6075_complete_picosdk PRIVATE
    pico_stdlib
    hardware_i2c)

pico_enable_stdio_usb(veml6075_complete_picosdk 1)
pico_enable_stdio_uart(veml6075_complete_picosdk 0)

pico_add_extra_outputs(veml6075_complete_picosdk)
