# Peace Walker from the HD Collection, recompiled with ReXGlue.
cmake_minimum_required(VERSION 3.25)
project(mgspw LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 23)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

find_package(rexglue 0.16.0 REQUIRED CONFIG)
rexglue_project(mgspw OUTPUT_DIR generated/mgspw)
include(../common/recomp.cmake)
recomp_game(mgspw LABEL "MGS PW HD Recomp" VERSION 0.15 VERSION_CODE 18)
