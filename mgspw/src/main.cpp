// Peace Walker HD recomp. Runs from the player's own disc 2 image.
#include <algorithm>
#include <cctype>
#include <cstdlib>
#include <filesystem>
#include <string>
#include <system_error>

#include <rex/app/title_app.h>
#include <rex/logging/log_category.h>
#include <rex/settings_registry.h>
#include <rex/ui/dialog.h>
#include <rex/ui/ui_system.h>

#include "generated/mgspw/mgspw_init.h"
#include "blackbox.h"
#include "perf.h"
#include "prompts.h"

#if REX_PLATFORM_ANDROID
#include <dlfcn.h>

#include <cstdint>
#include <format>

#include <adrenotools/driver.h>

// Opens the GPU driver that the launcher chose and hands its loader to the renderer.
static std::string g_driver_note = "GPU driver: built in";
static void OpenChosenDriver() {
  const char* folder = std::getenv("MGS2_DRIVER_DIR");
  const char* library = std::getenv("MGS2_DRIVER_LIBRARY");
  const char* hooks = std::getenv("MGS2_HOOK_DIR");
  if (!folder || !library || !hooks) {
    return;
  }
  void* loader = adrenotools_open_libvulkan(RTLD_NOW | RTLD_LOCAL, ADRENOTOOLS_DRIVER_CUSTOM,
                                            nullptr, hooks, folder, library, nullptr, nullptr);
  if (!loader) {
    g_driver_note = std::format("GPU driver {} did not open, using the built in one", library);
    return;
  }
  setenv("REXGLUE_VULKAN_LOADER_HANDLE",
         std::format("{:x}", reinterpret_cast<std::uintptr_t>(loader)).c_str(), 1);
  const char* name = std::getenv("MGS2_DRIVER_NAME");
  g_driver_note = std::format("GPU driver: {}", name ? name : library);
}
static std::string DriverNote() {
  return g_driver_note;
}
#else
static std::string DriverNote() {
  return "GPU driver: the one of this PC";
}
#endif

namespace fs = std::filesystem;

class MgsPwApp : public rex::app::TitleApp {
 public:
  MgsPwApp() : TitleApp("mgspw", GetRecompiledModule()) {}

  /** MGS2_FPS=1 shows the frame rate. MGS2_PERF=1 records performance. */
  void StartPerf() {
    const auto level = [](const char* name) {
      const char* value = std::getenv(name);
      return value ? std::atoi(value) : 0;
    };
    perf::ShowFps(level("MGS2_FPS") > 0);
    perf::AddFpsOverlay(GetUI());
    if (const int record = level("MGS2_PERF"); record > 0) {
      // The app folder, where ReXGlue keeps its logs too.
      if (const char* data = std::getenv("XDG_DATA_HOME")) {
        perf::Start(fs::path(data) / "mgspw" / "logs", false, DriverNote());
      }
    }
  }

  // Uses the remembered disc, then any .iso in the app's folder, then asks.
  bool FindDisc() {
    auto setting = REX_SETTINGS().Find("title.game_root");
    if (setting && !(*setting)->GetText().empty()) {
      return true;
    }
    fs::path disc = DiscInAppFolder();
    if (disc.empty()) {
      rex::ui::FileDialogConfig dialog;
      dialog.title = "Choose your MGS HD Collection disc 2 ISO";
      auto chosen = GetUI().ShowFileDialog(dialog);
      if (!chosen || chosen->empty()) {
        ReportError("No disc image was chosen. Peace Walker needs your disc 2 ISO.");
        return false;
      }
      disc = chosen->front();
    }
    if (!REX_SETTINGS().SetText("title.game_root", disc.string())) {
      ReportError("The disc image could not be selected.");
      return false;
    }
    if (!rex::app::SaveSettings()) {
      REXLOG_WARN("The disc choice was not saved, so the app will ask again");
    }
    return true;
  }

 protected:
  rex::Result<void> OnConfigure(rex::SettingsRegistry& settings) override {
    // Codec voices are only in the center channel, which a stereo device can drop from 5.1 output.
    if (auto stereo = settings.SetText(rex::SettingLayer::kTitle, "apu.force_stereo", "true");
        !stereo) {
      return stereo;
    }
    const char* recording = std::getenv("MGS2_PERF");
    for (const auto& [name, value] :
         {// The game only samples the pictures that it resolves, and mostly all of them.
          std::pair{"gpu.vulkan.resolve_to_textures", "true"},
          // It starts each frame with a 4x MSAA rectangle on the surface that it draws to without.
          std::pair{"gpu.xenos.msaa_rectangles_as_1x", "true"},
          std::pair{"gpu.xenos.triangle_overwrites", "true"},
          std::pair{"gpu.vulkan.separate_signed_textures", "true"},
          std::pair{"gpu.xenos.fast_pixel_math", "true"},
          std::pair{"gpu.vulkan.time_passes_seconds",
                    recording && std::atoi(recording) > 0 ? "10" : "0"}}) {
      if (auto set = settings.SetText(rex::SettingLayer::kTitle, name, value); !set) {
        return set;
      }
    }
    return rex::Ok();
  }

  rex::Result<void> OnTitleLaunch(rex::kernel::TitleRuntime&) override {
    // The SDK has put its signal handlers in by now, and no game code ran yet.
    if (const char* folder = std::getenv("MGS2_BLACKBOX_DIR")) {
      blackbox::Install(folder);
    }
    return rex::Ok();
  }

 private:
  static fs::path DiscInAppFolder() {
    const char* folder = std::getenv("XDG_DATA_HOME");  // set by ReXActivity
    if (!folder) {
      return {};
    }
    std::error_code error;
    for (fs::directory_iterator it(folder, error), end; !error && it != end; it.increment(error)) {
      std::string extension = it->path().extension().string();
      std::ranges::transform(extension, extension.begin(),
                             [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
      if (extension == ".iso") {
        return it->path();
      }
    }
    return {};
  }
};

static int MgsPwMain(MgsPwApp& app, const rex::CLIArgList& args) {
#if REX_PLATFORM_ANDROID
  OpenChosenDriver();
#endif
  const bool started = static_cast<bool>(app.Init(args));
#if REX_PLATFORM_ANDROID
  if (started) {
    REXLOG_INFO("{}", g_driver_note);
  }
#endif
  if (started) {
    prompts::SetUp(app.GetUI());
  }
  if (started && app.FindDisc() && app.LaunchTitle()) {
    app.StartPerf();
    app.Run();
  }
  perf::Stop();
  return app.Shutdown();
}
REX_TITLE_APP_MAIN(MgsPwApp, MgsPwMain)
