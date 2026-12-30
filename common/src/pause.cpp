#include "pause.h"

#include <atomic>
#include <condition_variable>
#include <mutex>

#include <rex/logging/log_category.h>
#include <rex/settings_registry.h>

#include "perf.h"

namespace game_pause {
namespace {
std::atomic<bool> g_paused{false};
std::atomic<int> g_frame_limit{0};
std::mutex g_lock;
std::condition_variable g_changed;
}  // namespace

void Set(bool paused) {
  {
    std::lock_guard guard(g_lock);
    g_paused = paused;
  }
  g_changed.notify_all();
}

void Wait() {
  if (!g_paused.load(std::memory_order_relaxed)) {
    return;
  }
  std::unique_lock lock(g_lock);
  g_changed.wait(lock, [] { return !g_paused; });
}

int FrameLimit() {
  return g_frame_limit.load(std::memory_order_relaxed);
}

}  // namespace game_pause

#if REX_PLATFORM_ANDROID
#include <jni.h>

extern "C" JNIEXPORT void JNICALL Java_com_mgshd_recomp_GameActivity_nativeSetPaused(
    JNIEnv*, jclass, jboolean paused) {
  game_pause::Set(paused);
}
extern "C" JNIEXPORT void JNICALL Java_com_mgshd_recomp_GameActivity_nativeFrameLimit(
    JNIEnv*, jclass, jint fps) {
  game_pause::g_frame_limit = fps;
}
extern "C" JNIEXPORT void JNICALL Java_com_mgshd_recomp_GameActivity_nativeHalfRate(
    JNIEnv*, jclass, jboolean on) {
  static bool applied = false;  // only the activity's thread
  perf::SetDrawEvery(on ? 2 : 1);
  if (applied == bool(on)) {
    return;
  }
  if (REX_SETTINGS().SetText("gpu.vulkan.draw_every_frames", on ? "2" : "1")) {
    applied = on;
  } else {
    REXLOG_WARN("The frame rate could not be set");
  }
}
extern "C" JNIEXPORT void JNICALL Java_com_mgshd_recomp_GameActivity_nativeShowFps(
    JNIEnv*, jclass, jboolean show) {
  perf::ShowFps(show);
}
#endif

#ifdef MGS2_AUDIO_DUMP  // test build: paused while the file in MGS2_PAUSE_FILE exists
#include <chrono>
#include <cstdlib>
#include <filesystem>
#include <thread>

static const bool g_watching = [] {
  if (const char* path = std::getenv("MGS2_PAUSE_FILE")) {
    std::thread([path] {
      for (bool paused = false;; std::this_thread::sleep_for(std::chrono::milliseconds(50))) {
        std::error_code ignored;
        if (const bool wanted = std::filesystem::exists(path, ignored); wanted != paused) {
          game_pause::Set(paused = wanted);
        }
      }
    }).detach();
  }
  return true;
}();
#endif
