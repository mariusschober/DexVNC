cmake_minimum_required(VERSION 3.22.1)
project(dexvnc C CXX)

# Skeleton: JNI stubs only. The TigerVNC core is added by the coordinator (M1).
add_library(dexvnc SHARED dexvnc/JniStub.cpp)
target_link_libraries(dexvnc android log)
