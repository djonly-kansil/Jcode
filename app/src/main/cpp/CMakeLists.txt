cmake_minimum_required(VERSION 3.22.1)
project(jcode_pty C)

add_library(
    jcode_pty
    SHARED
    jcode_pty.c
)

find_library(
    log-lib
    log
)

target_link_libraries(
    jcode_pty
    ${log-lib}
)
