#include "pad.h"

#include <algorithm>
#include <atomic>
#include <cmath>
#include <chrono>
#include <cstdlib>

namespace {
std::atomic<bool> g_stealth_walk{false};
/** The touch controls: buttons in the low 16 bits, then the left and the right trigger. */
std::atomic<uint32_t> g_touch{0};
/** Their sticks: left x, left y, right x, right y, 16 bits each from the low end. */
std::atomic<uint64_t> g_touch_sticks{0};
std::atomic<std::chrono::steady_clock::time_point> g_in_play{};
std::atomic<bool> g_tap_start{false};

// The state, big endian: packet (32 bits), buttons (16), triggers (2 x 8), sticks (4 x 16).
int Get(const uint8_t* at) {
  return static_cast<int16_t>(at[0] << 8 | at[1]);
}
void Set(uint8_t* at, int value) {
  at[0] = static_cast<uint8_t>(value >> 8);
  at[1] = static_cast<uint8_t>(value);
}
}  // namespace

#ifdef MGS2_AUDIO_DUMP  // test build: the gamepad and the touch controls from files
#include <cstdio>
#include <unistd.h>
static void Test(uint8_t* state) {
  g_stealth_walk = access("/tmp/stealth.txt", F_OK) == 0;
  if (FILE* file = std::fopen("/tmp/touch.txt", "r")) {  // as nativeTouch gets it, in hex
    unsigned touch = 0, left = 0, right = 0;
    if (std::fscanf(file, "%x %x %x", &touch, &left, &right) == 3) {
      pad::Touch(touch, left, right);
    }
    std::fclose(file);
  }
  if (FILE* file = std::fopen(std::getenv("PAD_FILE") ? std::getenv("PAD_FILE") : "/tmp/pad.txt", "r")) {  // buttons(hex) lt rt lx ly rx ry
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

// Adds what the fingers hold to what the gamepad has. Of a stick the one that is tilted more counts.
static void AddTouch(uint8_t* state) {
  const uint32_t touch = g_touch.load(std::memory_order_relaxed);
  const uint64_t sticks = g_touch_sticks.load(std::memory_order_relaxed);
  if (touch == 0 && sticks == 0) {
    return;
  }
  Set(state + 4, Get(state + 4) | static_cast<int>(touch & 0xFFFF));
  state[6] = std::max(state[6], static_cast<uint8_t>(touch >> 16));
  state[7] = std::max(state[7], static_cast<uint8_t>(touch >> 24));
  for (int stick = 0; stick < 2; ++stick) {
    uint8_t* at = state + 8 + stick * 4;
    const int x = static_cast<int16_t>(sticks >> (stick * 32)), y = static_cast<int16_t>(sticks >> (stick * 32 + 16));
    if (std::hypot(x, y) > std::hypot(Get(at), Get(at + 2))) {
      Set(at, x);
      Set(at + 2, y);
    }
  }
}

void pad::Touch(uint32_t buttons, uint32_t left, uint32_t right) {
  g_touch.store(buttons, std::memory_order_relaxed);
  g_touch_sticks.store(uint64_t{right} << 32 | left, std::memory_order_relaxed);
}

void pad::TapStart(bool on) {
  g_tap_start.store(on, std::memory_order_relaxed);
}

void pad::InPlay() {
  g_in_play.store(std::chrono::steady_clock::now(), std::memory_order_relaxed);
}

void pad::Apply(uint8_t* state, int tilt, uint16_t keep_buttons, bool keep_left, bool keep_right) {
#ifdef MGS2_AUDIO_DUMP
  Test(state);
#endif
  AddTouch(state);
  if (g_tap_start.load(std::memory_order_relaxed)) {
    const auto now = std::chrono::steady_clock::now().time_since_epoch();
    if (now % std::chrono::milliseconds(500) < std::chrono::milliseconds(150)) {
      Set(state + 4, Get(state + 4) | 0x10);
    }
  }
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
extern "C" JNIEXPORT void JNICALL Java_com_mgshd_recomp_GameActivity_nativeTouch(
    JNIEnv*, jclass, jint buttons, jint left_trigger, jint right_trigger, jint left, jint right) {
  pad::Touch(static_cast<uint32_t>(buttons & 0xFFFF) | static_cast<uint32_t>(left_trigger & 255) << 16 |
                 static_cast<uint32_t>(right_trigger & 255) << 24,
             static_cast<uint32_t>(left), static_cast<uint32_t>(right));
}
#endif
