#include "pad.h"

#include <atomic>
#include <chrono>
#include <cstdlib>

namespace {
std::atomic<bool> g_stealth_walk{false};
std::atomic<std::chrono::steady_clock::time_point> g_in_play{};

// The state, big endian: packet (32 bits), buttons (16), triggers (2 x 8), sticks (4 x 16).
int Get(const uint8_t* at) {
  return static_cast<int16_t>(at[0] << 8 | at[1]);
}
void Set(uint8_t* at, int value) {
  at[0] = static_cast<uint8_t>(value >> 8);
  at[1] = static_cast<uint8_t>(value);
}
}  // namespace

#ifdef MGS2_AUDIO_DUMP  // test build: the gamepad from a file, and the choice by a file
#include <cstdio>
#include <unistd.h>
static void Test(uint8_t* state) {
  g_stealth_walk = access("/tmp/stealth.txt", F_OK) == 0;
  if (FILE* file = std::fopen("/tmp/pad.txt", "r")) {  // buttons(hex) lt rt lx ly rx ry
    unsigned buttons = 0;
    int v[6] = {};
    if (std::fscanf(file, "%x %d %d %d %d %d %d", &buttons, &v[0], &v[1], &v[2], &v[3], &v[4], &v[5]) == 7) {
      Set(state + 4, static_cast<int>(buttons));
      state[6] = static_cast<uint8_t>(v[0]);
      state[7] = static_cast<uint8_t>(v[1]);
      for (int i = 0; i < 4; ++i) {
        Set(state + 8 + i * 2, v[2 + i]);
      }
    }
    std::fclose(file);
  }
}
#endif

void pad::InPlay() {
  g_in_play.store(std::chrono::steady_clock::now(), std::memory_order_relaxed);
}

void pad::Apply(uint8_t* state, int tilt, uint16_t keep_buttons, bool keep_left, bool keep_right) {
#ifdef MGS2_AUDIO_DUMP
  Test(state);
#endif
  constexpr int kUp = 1, kDown = 2, kLeft = 4, kRight = 8, kTrigger = 30, kStick = 9000;
  const int buttons = Get(state + 4);
  if ((buttons & 15) == 0 || (buttons & keep_buttons) != 0 || (keep_left && state[6] > kTrigger) ||
      (keep_right && state[7] > kTrigger) || !g_stealth_walk.load(std::memory_order_relaxed) ||
      std::chrono::steady_clock::now() - g_in_play.load(std::memory_order_relaxed) >
          std::chrono::milliseconds(300)) {
    return;
  }
  Set(state + 4, buttons & ~15);
  if (std::abs(Get(state + 8)) > kStick || std::abs(Get(state + 10)) > kStick) {
    return;  // the stick decides
  }
  const int x = ((buttons & kRight) != 0) - ((buttons & kLeft) != 0);
  const int y = ((buttons & kUp) != 0) - ((buttons & kDown) != 0);
  if (x != 0 && y != 0) {
    tilt = tilt * 181 / 256;
  }
  Set(state + 8, x * tilt);
  Set(state + 10, y * tilt);
}

#ifdef __ANDROID__
#include <jni.h>

extern "C" JNIEXPORT void JNICALL Java_com_mgshd_recomp_GameActivity_nativeStealthPad(
    JNIEnv*, jclass, jboolean on) {
  g_stealth_walk = on;
}
#endif
