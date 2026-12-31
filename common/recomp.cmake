# What the recompiled games share: the performance display, the pause menu, the crash recorder, custom
# GPU drivers and the Android app. A game adds its hooks, its android/game.json and its icon.
#
#   recomp_game(<id> LABEL <name on the home screen> VERSION <x.y> VERSION_CODE <n>)
#
# The game's own sources are src/main.cpp and src/<id>_hooks.cpp, its bundled DLLs are found by codegen.
set(RECOMP_COMMON "${CMAKE_CURRENT_LIST_DIR}")
# Android 11. tools/check_api.py finds what the Java code uses of newer versions.
set(REXGLUE_ANDROID_MIN_API 30)

function(recomp_game id)
  cmake_parse_arguments(PARSE_ARGV 1 arg "" "LABEL;VERSION;VERSION_CODE" "")
  # Nothing calls it, and its 50000 calls in one function take a compiler 10 to 20 minutes.
  set_source_files_properties(generated/${id}/${id}_register.cpp PROPERTIES HEADER_FILE_ONLY ON)

  # OBJECT and never STATIC: an archive would silently drop the hooks.
  if (WIN32)  # only for tests with a second player
    set(device ${RECOMP_COMMON}/src/windows_stubs.cpp)
  else ()
    set(device ${RECOMP_COMMON}/src/perf.cpp ${RECOMP_COMMON}/src/blackbox.cpp ${RECOMP_COMMON}/src/threads.cpp)
  endif ()
  add_library(${id}_common OBJECT src/${id}_hooks.cpp ${device} ${RECOMP_COMMON}/src/pause.cpp ${RECOMP_COMMON}/src/frames.cpp
              ${RECOMP_COMMON}/src/gyro.cpp ${RECOMP_COMMON}/src/pad.cpp ${RECOMP_COMMON}/src/prompts.cpp)
  target_include_directories(${id}_common PRIVATE ${RECOMP_COMMON}/src)
  rexglue_setup_host_library(${id}_common)
  if (MGS2_AUDIO_DUMP)
    target_compile_definitions(${id}_common PRIVATE MGS2_AUDIO_DUMP)
  endif ()

  if (ANDROID)
    add_library(${id} SHARED src/main.cpp)
  else ()
    add_executable(${id} src/main.cpp)
  endif ()
  target_include_directories(${id} PRIVATE ${RECOMP_COMMON}/src)
  rexglue_setup_target(${id})
  target_link_libraries(${id} PRIVATE ${id}_common)
  if (NOT ANDROID)
    return ()
  endif ()

  # Without this every call between game functions goes through the PLT.
  target_link_options(${id} PRIVATE -Wl,-Bsymbolic-functions)
  target_compile_options(${id}_recompiled PRIVATE -fno-stack-protector)

  # Custom GPU drivers (Turnip). The hook libraries go into the APK.
  add_subdirectory(${RECOMP_COMMON}/third_party/libadrenotools libadrenotools)
  target_link_libraries(${id} PRIVATE adrenotools)

  # The shared app and the game's own files in one folder, which aapt2 wants.
  set(app "${CMAKE_CURRENT_BINARY_DIR}/app")
  file(REMOVE_RECURSE "${app}")
  file(COPY "${RECOMP_COMMON}/android/res" "${RECOMP_COMMON}/android/assets"
            "${CMAKE_CURRENT_SOURCE_DIR}/android/res" DESTINATION "${app}")
  file(COPY "${CMAKE_CURRENT_SOURCE_DIR}/android/game.json" DESTINATION "${app}/assets")
  file(GLOB_RECURSE app_files CONFIGURE_DEPENDS "${RECOMP_COMMON}/android/*"
       "${CMAKE_CURRENT_SOURCE_DIR}/android/*")
  set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS ${app_files})

  # Needs patches/rexglue-0.16.0-android-drivers-and-launcher.patch in the SDK.
  set(RECOMP_VERSION ${arg_VERSION})
  set(RECOMP_VERSION_CODE ${arg_VERSION_CODE})
  file(GLOB REXGLUE_ANDROID_JAVA_SOURCES CONFIGURE_DEPENDS
       "${RECOMP_COMMON}/android/java/com/mgshd/recomp/*.java")
  set(REXGLUE_ANDROID_RESOURCES "${app}/res")
  set(REXGLUE_ANDROID_ASSETS "${app}/assets")
  set(REXGLUE_ANDROID_MANIFEST "${RECOMP_COMMON}/android/AndroidManifest.xml.in")
  rexglue_add_android_apk(
    ${id}_android
    TARGET ${id}
    PACKAGE com.mgshd.recomp.${id}
    LABEL "${arg_LABEL}"
    LIBRARIES main_hook hook_impl file_redirect_hook gsl_alloc_hook ${DLL_TARGETS}
  )
endfunction()
