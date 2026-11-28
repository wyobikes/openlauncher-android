# The path redirector the game runtime is started with (see redirect.c). Plain C with no
# dependencies; built for Android by the app's Gradle build, and for this computer so that the
# unit tests can run a real program through it.
cmake_minimum_required(VERSION 3.22)
project(ol_redirect C)

set(CMAKE_C_VISIBILITY_PRESET hidden)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

add_library(ol_redirect SHARED redirect.c)
target_compile_options(ol_redirect PRIVATE -Wall -Wextra -O2)
target_link_libraries(ol_redirect PRIVATE ${CMAKE_DL_LIBS})
if(ANDROID)
  # Devices with 16 KB memory pages refuse libraries aligned for 4 KB.
  target_link_options(ol_redirect PRIVATE -Wl,-z,max-page-size=16384)
endif()
