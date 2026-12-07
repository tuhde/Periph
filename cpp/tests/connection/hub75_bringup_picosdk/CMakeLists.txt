cmake_minimum_required(VERSION 3.13)
include($ENV{PICO_SDK_PATH}/pico_sdk_init.cmake)

project(hub75_bringup_picosdk C CXX ASM)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

pico_sdk_init()

set(CPP_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../../..)

add_executable(hub75_bringup_picosdk
    src/main.cpp
    ${CPP_DIR}/src/connection/HUB75Connection.cpp
)

target_include_directories(hub75_bringup_picosdk PRIVATE
    ${CPP_DIR}/src/connection
)

target_compile_options(hub75_bringup_picosdk PRIVATE -Wall -Wextra)

target_link_libraries(hub75_bringup_picosdk PRIVATE
    pico_stdlib
    hardware_clocks
    hardware_dma
    hardware_gpio
    hardware_pio)

pico_enable_stdio_usb(hub75_bringup_picosdk 1)
pico_enable_stdio_uart(hub75_bringup_picosdk 0)

pico_add_extra_outputs(hub75_bringup_picosdk)
