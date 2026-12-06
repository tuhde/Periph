cmake_minimum_required(VERSION 3.13)
include($ENV{PICO_SDK_PATH}/pico_sdk_init.cmake)

project(fxas21002c_complete_picosdk C CXX ASM)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

pico_sdk_init()

set(CPP_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../../../../..)

add_executable(fxas21002c_complete_picosdk
    src/main.cpp
    ${CPP_DIR}/src/chips/gyroscope/FXAS21002C.cpp
)
target_include_directories(fxas21002c_complete_picosdk PRIVATE
    ${CPP_DIR}/src/connection
    ${CPP_DIR}/src/chips/gyroscope
)
target_link_libraries(fxas21002c_complete_picosdk PRIVATE
    pico_stdlib
    hardware_i2c
)
pico_enable_stdio_usb(fxas21002c_complete_picosdk 1)
pico_enable_stdio_uart(fxas21002c_complete_picosdk 0)
pico_add_extra_outputs(fxas21002c_complete_picosdk)