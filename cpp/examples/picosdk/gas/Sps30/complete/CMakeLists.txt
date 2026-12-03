cmake_minimum_required(VERSION 3.13)
include($ENV{PICO_SDK_PATH}/pico_sdk_init.cmake)

project(sps30_complete_picosdk C CXX ASM)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

pico_sdk_init()

set(CPP_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../../../../..)

add_executable(sps30_complete_picosdk
    src/main.cpp
    ${CPP_DIR}/src/chips/gas/Sps30.cpp
)

target_include_directories(sps30_complete_picosdk PRIVATE
    ${CPP_DIR}/src/connection
    ${CPP_DIR}/src/chips/gas
)

target_link_libraries(sps30_complete_picosdk PRIVATE
    pico_stdlib
    hardware_i2c)

pico_enable_stdio_usb(sps30_complete_picosdk 1)
pico_enable_stdio_uart(sps30_complete_picosdk 0)

pico_add_extra_outputs(sps30_complete_picosdk)
