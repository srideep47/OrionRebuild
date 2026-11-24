cmake_minimum_required(VERSION 3.22.1)
project(orion_pty LANGUAGES C)
add_library(orion_pty SHARED pty.c)
target_compile_options(orion_pty PRIVATE -Wall -Wextra -Werror)
target_link_options(orion_pty PRIVATE
    "-Wl,-z,max-page-size=16384"
    "-Wl,-z,common-page-size=16384"
)
