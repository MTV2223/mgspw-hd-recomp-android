// Finished pictures of the game for the app, see TitleArt.java. The renderer is a library of its own,
// loaded by the runtime, so its functions are looked up when they are needed.
#include <cstdint>

#ifndef _WIN32
#include <dlfcn.h>

namespace {
using Start = void (*)(int);
using Take = int (*)(uint32_t*, int, int);
Start g_start = nullptr;
Take g_take = nullptr;

bool Find() {
  if (g_take == nullptr) {
    void* library = dlopen("librexgpu-xenos-vulkan.so", RTLD_NOW | RTLD_NOLOAD);
    if (library == nullptr) {
      return false;
    }
    g_start = reinterpret_cast<Start>(dlsym(library, "rex_frame_tap_start"));
    g_take = reinterpret_cast<Take>(dlsym(library, "rex_frame_tap_take"));
  }
  return g_start != nullptr && g_take != nullptr;
}
}  // namespace
#endif

#ifdef __ANDROID__
#include <jni.h>

/** Asks for a picture every so many milliseconds, 0 for none. False while there is no renderer. */
extern "C" JNIEXPORT jboolean JNICALL Java_com_mgshd_recomp_TitleArt_nativeStart(
    JNIEnv*, jclass, jint every_ms) {
  if (!Find()) {
    return JNI_FALSE;
  }
  g_start(every_ms);
  return JNI_TRUE;
}

/** Fills in the next picture, scaled to the size. False if there is no new one. */
extern "C" JNIEXPORT jboolean JNICALL Java_com_mgshd_recomp_TitleArt_nativeTake(
    JNIEnv* env, jclass, jintArray pixels, jint width, jint height) {
  if (g_take == nullptr || env->GetArrayLength(pixels) < width * height) {
    return JNI_FALSE;
  }
  jint* to = env->GetIntArrayElements(pixels, nullptr);
  if (to == nullptr) {
    return JNI_FALSE;
  }
  const int taken = g_take(reinterpret_cast<uint32_t*>(to), width, height);
  env->ReleaseIntArrayElements(pixels, to, taken != 0 ? 0 : JNI_ABORT);
  return taken != 0;
}
#elif defined(MGS2_AUDIO_DUMP)  // test build: the same pictures in files, one after the other
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <string>
#include <thread>
#include <vector>

static const bool g_test = [] {
  if (const char* folder = std::getenv("FRAME_DIR")) {
    std::thread([folder = std::string(folder)] {
      std::vector<uint32_t> pixels(1280 * 720);
      for (int next = 0;;) {
        std::this_thread::sleep_for(std::chrono::milliseconds(20));
        if (!Find()) continue;
        g_start(160);
        if (g_take(pixels.data(), 1280, 720) == 0) continue;
        const std::string name = folder + "/" + std::to_string(next++);
        if (FILE* file = std::fopen((name + ".part").c_str(), "wb")) {
          std::fwrite(pixels.data(), 4, pixels.size(), file);
          std::fclose(file);
          std::rename((name + ".part").c_str(), (name + ".raw").c_str());
        }
      }
    }).detach();
  }
  return true;
}();
#endif
