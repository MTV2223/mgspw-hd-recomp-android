#include "gyro.h"

#include <chrono>
#include <mutex>

namespace gyro {
namespace {
std::mutex g_lock;
Turn g_turn{};
std::chrono::steady_clock::time_point g_taken;
}  // namespace

void Add(Turn turn) {
  std::lock_guard guard(g_lock);
  g_turn.yaw += turn.yaw;
  g_turn.pitch += turn.pitch;
}

Turn Take() {
  std::lock_guard guard(g_lock);
  const auto now = std::chrono::steady_clock::now();
  const Turn turn = now - g_taken < std::chrono::milliseconds(500) ? g_turn : Turn{};
  g_taken = now;
  g_turn = {};
  return turn;
}

}  // namespace gyro

#ifdef __ANDROID__
#include <jni.h>

extern "C" JNIEXPORT void JNICALL Java_com_mgshd_recomp_GyroAim_nativeGyro(JNIEnv*, jclass,
                                                                         jfloat yaw, jfloat pitch) {
  gyro::Add({yaw, pitch});
}
#endif

#ifdef MGS2_AUDIO_DUMP  // test build: turns by the "yaw pitch" in the file MGS2_GYRO_FILE, once
#include <cstdio>
#include <cstdlib>
#include <thread>

static const bool g_watching = [] {
  if (const char* path = std::getenv("MGS2_GYRO_FILE")) {
    std::thread([path] {
      for (;; std::this_thread::sleep_for(std::chrono::milliseconds(20))) {
        if (FILE* file = std::fopen(path, "r")) {
          gyro::Turn turn{};
          if (std::fscanf(file, "%f %f", &turn.yaw, &turn.pitch) == 2) {
            gyro::Add(turn);
          }
          std::fclose(file);
          std::remove(path);
        }
      }
    }).detach();
  }
  return true;
}();
#endif
