cmake_minimum_required(VERSION 3.20)
find_package(Zephyr REQUIRED HINTS $ENV{ZEPHYR_BASE})
project(uc1701_test_zephyr)

set(CPP_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../../..)

target_sources(app PRIVATE
    src/main.cpp
    ${CPP_DIR}/src/chips/display/UC1701.cpp
    ${CPP_DIR}/src/chips/display/ST7565.cpp
    ${CPP_DIR}/src/chips/display/MonoOledBase.cpp
)
target_include_directories(app PRIVATE
    ${CPP_DIR}/src/connection
    ${CPP_DIR}/src/chips/display
    ${CMAKE_CURRENT_SOURCE_DIR}/..
)
