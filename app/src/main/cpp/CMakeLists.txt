cmake_minimum_required(VERSION 3.22.1)
project(kc CXX)

add_library(kc SHARED native.cpp)
set_target_properties(kc PROPERTIES CXX_STANDARD 17)
target_compile_options(kc PRIVATE -O2 -fvisibility=hidden -fno-exceptions -fno-rtti -fstack-protector-strong)
# -s strips symbols; 16 KB pages required by Play for targetSdk 35+.
target_link_options(kc PRIVATE -s -Wl,--gc-sections -Wl,-z,max-page-size=16384)
target_link_libraries(kc dl)
# PWA start URL: compiled only into libkc (XOR-encoded), never into the DEX. Set in app/build.gradle.kts.
if(NOT KC_URL)
    message(FATAL_ERROR "KC_URL not set")
endif()
target_compile_definitions(kc PRIVATE "KC_URL=\"${KC_URL}\"")
