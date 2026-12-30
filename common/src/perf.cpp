#include "perf.h"

#include "blackbox.h"

#include <algorithm>
#include <array>
#include <atomic>
#include <cerrno>
#include <chrono>
#include <csignal>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <ctime>
#include <fstream>
#include <map>
#include <memory>
#include <string>
#include <thread>
#include <vector>

#include <dirent.h>
#include <fcntl.h>
#include <link.h>
#include <sys/syscall.h>
#include <ucontext.h>
#include <unistd.h>

#include <imgui.h>

#include <rex/gpu/graphics_system.h>
#include <rex/logging/log_category.h>
#include <rex/module.h>

namespace perf {
namespace {

using Clock = std::chrono::steady_clock;

std::atomic<int> g_draw_every{1};

/** Of the frames that are drawn. */
rex::gpu::FrameStats Frames() {
  auto* graphics = REX_INTERFACE(::rex::gpu::IGraphicsSystem);
  auto stats = graphics ? graphics->GetFrameStats() : rex::gpu::FrameStats{};
  const int every = g_draw_every.load(std::memory_order_relaxed);
  stats.fps /= every;
  stats.frame_time_ms *= every;
  return stats;
}

std::atomic<bool> g_show_fps{true};
std::atomic<bool> g_guard{false};

class FpsOverlay final : public rex::ui::DialogBase {
 public:
  bool Draw(ImGuiIO& io) override {
    if (!g_show_fps) {
      return true;
    }
    const auto stats = Frames();
    // Top center: the life bar is on the left and the radar on the right.
    ImGui::SetNextWindowPos(ImVec2(io.DisplaySize.x * 0.5f, io.DisplaySize.y * 0.01f),
                            ImGuiCond_Always, ImVec2(0.5f, 0.0f));
    ImGui::SetNextWindowBgAlpha(0.45f);
    constexpr auto kFlags = ImGuiWindowFlags_NoDecoration | ImGuiWindowFlags_NoInputs |
                            ImGuiWindowFlags_NoNav | ImGuiWindowFlags_NoSavedSettings |
                            ImGuiWindowFlags_AlwaysAutoResize |
                            ImGuiWindowFlags_NoFocusOnAppearing;
    if (ImGui::Begin("##fps", nullptr, kFlags)) {
      ImGui::SetWindowFontScale(std::max(1.0f, io.DisplaySize.y / 360.0f));
      ImGui::Text("%.0f FPS", stats.fps);
    }
    ImGui::End();
    return true;
  }
  // Drawn along with the game's frames. It must not cause frames of its own.
  bool NeedsContinuousPaint() const override { return false; }
};

long ReadNumber(const char* path) {
  long value = -1;
  if (FILE* file = std::fopen(path, "re")) {
    if (std::fscanf(file, "%ld", &value) != 1) {
      value = -1;
    }
    std::fclose(file);
  }
  return value;
}

struct Thread {
  std::string name;
  unsigned long long ticks = 0;
  int core = -1;
};

std::map<int, Thread> ReadThreads() {
  std::map<int, Thread> threads;
  DIR* folder = opendir("/proc/self/task");
  if (!folder) {
    return threads;
  }
  while (const dirent* entry = readdir(folder)) {
    const int id = std::atoi(entry->d_name);
    if (id <= 0) {
      continue;
    }
    std::ifstream file("/proc/self/task/" + std::to_string(id) + "/stat");
    std::string line;
    if (!std::getline(file, line)) {
      continue;
    }
    const size_t open = line.find('('), close = line.rfind(')');
    if (open == std::string::npos || close == std::string::npos) {
      continue;
    }
    Thread thread;
    thread.name = line.substr(open + 1, close - open - 1);
    unsigned long long user = 0, system = 0;
    // Fields after the name: state is 3, user time 14, system time 15 and the last core 39.
    int field = 3;
    for (size_t at = close + 2; at < line.size(); ++field) {
      const size_t end = std::min(line.find(' ', at), line.size());
      if (field == 14) {
        user = std::strtoull(line.c_str() + at, nullptr, 10);
      } else if (field == 15) {
        system = std::strtoull(line.c_str() + at, nullptr, 10);
      } else if (field == 39) {
        thread.core = std::atoi(line.c_str() + at);
      }
      at = end + 1;
    }
    thread.ticks = user + system;
    threads.emplace(id, std::move(thread));
  }
  closedir(folder);
  return threads;
}

// Samples. The signal handler only stores into this fixed ring.
struct Sample {
  std::uintptr_t pc, caller;
  int thread;
};
constexpr size_t kRing = 1 << 16;
std::array<Sample, kRing> g_ring;
std::atomic<size_t> g_ring_end{0};
constexpr int kSignal = SIGPROF;

void OnSample(int, siginfo_t*, void* context) {
  const int saved = errno;
  const auto* machine = &static_cast<ucontext_t*>(context)->uc_mcontext;
  Sample sample = {};
#if defined(__aarch64__)
  sample.pc = machine->pc;
  sample.caller = machine->regs[30];
#elif defined(__x86_64__)
  sample.pc = static_cast<std::uintptr_t>(machine->gregs[REG_RIP]);
#endif
  sample.thread = static_cast<int>(syscall(SYS_gettid));
  g_ring[g_ring_end.fetch_add(1, std::memory_order_relaxed) % kRing] = sample;
  errno = saved;
}

struct Module {
  std::uintptr_t start, end, base;
  std::string name;
};

std::vector<Module> ReadModules() {
  std::vector<Module> modules;
  dl_iterate_phdr(
      [](dl_phdr_info* info, size_t, void* out) {
        std::string name = info->dlpi_name ? info->dlpi_name : "";
        name = name.substr(name.rfind('/') + 1);
        for (int i = 0; i < info->dlpi_phnum; ++i) {
          const auto& header = info->dlpi_phdr[i];
          if (header.p_type == PT_LOAD && (header.p_flags & PF_X)) {
            const std::uintptr_t start = info->dlpi_addr + header.p_vaddr;
            static_cast<std::vector<Module>*>(out)->push_back(
                {start, start + header.p_memsz, info->dlpi_addr, name.empty() ? "main" : name});
          }
        }
        return 0;
      },
      &modules);
  return modules;
}

std::string Where(const std::vector<Module>& modules, std::uintptr_t address) {
  char text[160];
  for (const Module& module : modules) {
    if (address >= module.start && address < module.end) {
      std::snprintf(text, sizeof(text), "%s+0x%lx", module.name.c_str(),
                    static_cast<unsigned long>(address - module.base));
      return text;
    }
  }
  return "?";
}

std::atomic<bool> g_running{false};
std::thread g_recorder;

/**
 * Finds out how the Turnip driver should draw. With tiles (gmem) every draw of a pass runs once for
 * each tile, without (sysmem) all pixels go through main memory. The driver's own choice goes by
 * bandwidth and doesn't count draws. It reads the file named by TU_DEBUG_FILE again on each change.
 */
class DriverModeTuner {
 public:
  DriverModeTuner() {
    if (const char* path = std::getenv("TU_DEBUG_FILE")) {
      path_ = path;
    }
  }
  const char* Name() const { return path_.empty() ? "-" : kModes[mode_].name; }

  /** Takes the measurements of the last second. */
  void Tick(double fps, long gpu_busy) {
    if (path_.empty() || !std::getenv("MGS2_TEST_DRIVER_MODES")) {
      return;  // the test itself costs frames, so only for detailed recordings
    }
    ++since_test_;
    if (!testing_) {
      loaded_ = gpu_busy >= 95 && fps < 57.0 / g_draw_every && fps > 5.0 ? loaded_ + 1 : 0;
      if (loaded_ >= 3 && since_test_ > wait_) {
        testing_ = true;
        best_ = mode_;
        sums_ = {};
        test_ = 0;
        second_ = 0;
        Set(0);
      }
      return;
    }
    if (gpu_busy < 90 || fps < 5.0) {  // another scene, which can't be compared
      testing_ = false;
      since_test_ = 0;
      wait_ = 5;
      Set(best_);
      return;
    }
    if (++second_ > 1) {  // the first one is still partly the mode before
      sums_[test_] += fps;
    }
    if (second_ < 4) {
      return;
    }
    second_ = 0;
    if (++test_ < kModes.size()) {
      Set(test_);
      return;
    }
    testing_ = false;
    since_test_ = 0;
    wait_ = 300;
    for (size_t i = 0; i < kModes.size(); ++i) {
      if (sums_[i] > sums_[best_] * 1.03) {
        best_ = i;
      }
    }
    Set(best_);
  }

 private:
  struct Mode {
    const char* name;
    const char* flags;
  };
  static constexpr std::array<Mode, 3> kModes = {{{"auto", ""}, {"sysmem", "sysmem"}, {"gmem", "gmem"}}};

  void Set(size_t mode) {
    mode_ = mode;
    if (FILE* file = std::fopen(path_.c_str(), "we")) {
      std::fputs(kModes[mode].flags, file);
      std::fclose(file);
    }
  }

  std::string path_;
  /** GameActivity writes the same mode to the file, it was 15% faster than the others on the RP6. */
  size_t mode_ = 1, best_ = 1, test_ = 0;
  std::array<double, kModes.size()> sums_ = {};
  int second_ = 0, loaded_ = 0, since_test_ = 0, wait_ = 0;
  bool testing_ = false;
};

/** The value of a line such as "VmRSS:  123 kB" in megabytes, or -1. */
long ReadMegabytes(const char* path, const std::string& name) {
  std::ifstream file(path);
  for (std::string line; std::getline(file, line);) {
    if (line.starts_with(name)) {
      return std::atol(line.c_str() + name.size()) / 1024;
    }
  }
  return -1;
}

/** What the GPU driver has allocated in all apps, or -1. */
long GpuMegabytes() {
  const long bytes = ReadNumber("/sys/class/kgsl/kgsl/page_alloc");
  return bytes < 0 ? -1 : bytes >> 20;
}

/** Writes ReXGlue's current log to the storage. */
void SyncNewestLog(const std::filesystem::path& folder) {
  std::error_code error;
  std::filesystem::path newest;
  std::filesystem::file_time_type newest_time;
  for (std::filesystem::directory_iterator it(folder, error), end; !error && it != end;
       it.increment(error)) {
    std::error_code ignored;
    const auto time = it->last_write_time(ignored);
    if (it->path().extension() == ".log" && (newest.empty() || time > newest_time)) {
      newest = it->path();
      newest_time = time;
    }
  }
  if (const int file = newest.empty() ? -1 : open(newest.c_str(), O_WRONLY | O_CLOEXEC); file >= 0) {
    fdatasync(file);
    close(file);
  }
}

/**
 * A GPU that never finishes its work also stops the phone's own screen. Without this only a forced
 * power off helps. The end of the app frees the GPU.
 */
class HangRescue {
 public:
  void Tick(unsigned long long frames, long gpu_busy, FILE* csv) {
    seconds_ = frames == 0 && gpu_busy >= 90 && played_ ? seconds_ + 1 : 0;
    played_ = played_ || frames > 10;
    if (seconds_ < 6) {
      return;
    }
    std::fprintf(csv, "# The GPU was busy for 6 seconds without a frame, so the app ended itself\n");
    std::fflush(csv);
    fdatasync(fileno(csv));
    kill(getpid(), SIGKILL);
  }

 private:
  int seconds_ = 0;
  bool played_ = false;
};

void Record(std::filesystem::path folder, bool sample, std::string note) {
  std::error_code ignored;
  std::filesystem::create_directories(folder, ignored);
  // One pair of files for each run, so that runs can be compared.
  const std::string run = std::to_string(std::time(nullptr)) + ".csv";
  const std::filesystem::path samples = folder / ("samples-" + run);
  FILE* csv = std::fopen((folder / ("perf-" + run)).c_str(), "we");
  if (!csv) {
    return;
  }
  std::fprintf(csv, "# %s\n", note.c_str());
  std::fprintf(csv, "seconds,fps,frame_ms,frames,gpu_busy_percent,gpu_mhz,core_mhz,driver_mode,"
                    "title_draws_per_frame,host_draws_per_frame,app_mb,free_mb,gpu_mb,"
                    "threads(name:percent_of_a_core@core)\n");
  if (sample) {
    struct sigaction action = {};
    action.sa_sigaction = &OnSample;
    action.sa_flags = SA_SIGINFO | SA_RESTART | SA_ONSTACK;
    sigaction(kSignal, &action, nullptr);
  }

  const double tick = 100.0 / static_cast<double>(sysconf(_SC_CLK_TCK));
  const int self = static_cast<int>(syscall(SYS_gettid));
  const int process = getpid();
  const auto began = Clock::now();
  auto last = began;
  auto before = ReadThreads();
  auto frames_before = Frames().frame_count;
  std::uint64_t title_draws_before = 0, host_draws_before = 0;
  size_t ring_begin = 0;
  std::map<std::string, std::map<std::pair<std::uintptr_t, std::uintptr_t>, int>> counts;
  std::vector<int> busy;
  int seconds = 0;
  DriverModeTuner tuner;
  HangRescue hang;
  long available_noted = 0;

  while (g_running) {
    if (sample && !busy.empty()) {
      for (int id : busy) {
        syscall(SYS_tgkill, process, id, kSignal);
      }
      std::this_thread::sleep_for(std::chrono::milliseconds(5));
    } else {
      std::this_thread::sleep_for(std::chrono::milliseconds(100));
    }
    const auto now = Clock::now();
    if (const long available = ReadMegabytes("/proc/meminfo", "MemAvailable:"); g_guard && available >= 0) {
      if (available + 250 < available_noted) {
        std::fprintf(csv, "# %.1f s: %ld MB free, %ld MB GPU\n",
                     std::chrono::duration<double>(now - began).count(), available, GpuMegabytes());
        std::fflush(csv);
        SyncNewestLog(folder);
        fdatasync(fileno(csv));
      }
      available_noted = available;
      if (available < 450) {
        std::fprintf(csv, "# Memory ran out, so the app ended itself before the device stops\n");
        std::fflush(csv);
        fdatasync(fileno(csv));
        kill(getpid(), SIGKILL);
      }
    }
    if (now - last < std::chrono::seconds(1)) {
      continue;
    }
    blackbox::Refresh();
    const double elapsed = std::chrono::duration<double>(now - last).count();
    last = now;

    auto threads = ReadThreads();
    std::vector<std::pair<double, int>> load;
    for (const auto& [id, thread] : threads) {
      const auto old = before.find(id);
      const auto used = thread.ticks - (old == before.end() ? 0 : old->second.ticks);
      if (id != self && used > 0) {
        load.emplace_back(static_cast<double>(used) * tick / elapsed, id);
      }
    }
    std::ranges::sort(load, std::greater{});

    const auto stats = Frames();
    const long gpu_busy = ReadNumber("/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage");
    std::fprintf(csv, "%.0f,%.1f,%.2f,%llu,%ld,%ld,",
                 std::chrono::duration<double>(now - began).count(), stats.fps,
                 stats.frame_time_ms,
                 static_cast<unsigned long long>(stats.frame_count - frames_before),
                 gpu_busy,
                 ReadNumber("/sys/class/kgsl/kgsl-3d0/clock_mhz"));
    const auto frames = stats.frame_count - frames_before;
    frames_before = stats.frame_count;
    for (int core = 0; core < 8; ++core) {
      char path[80];
      std::snprintf(path, sizeof(path), "/sys/devices/system/cpu/cpu%d/cpufreq/scaling_cur_freq",
                    core);
      const long khz = ReadNumber(path);
      std::fprintf(csv, "%s%ld", core ? " " : "", khz < 0 ? -1 : khz / 1000);
    }
    const std::uint64_t title_draws = stats.title_draw_count;
    const std::uint64_t host_draws = stats.host_draw_count;
    const std::uint64_t drawn_frames = std::max<std::uint64_t>(frames, 1);
    std::fprintf(csv, ",%s,%llu,%llu,%ld,%ld,%ld,", tuner.Name(),
                 static_cast<unsigned long long>((title_draws - title_draws_before) / drawn_frames),
                 static_cast<unsigned long long>((host_draws - host_draws_before) / drawn_frames),
                 ReadMegabytes("/proc/self/status", "VmRSS:"),
                 ReadMegabytes("/proc/meminfo", "MemAvailable:"),
                 GpuMegabytes());
    title_draws_before = title_draws;
    host_draws_before = host_draws;
    tuner.Tick(stats.fps, gpu_busy);
    busy.clear();
    for (size_t i = 0; i < load.size() && i < 12; ++i) {
      const auto& thread = threads[load[i].second];
      std::fprintf(csv, "%s%s/%d:%.0f@%d", i ? " | " : "", thread.name.c_str(), load[i].second,
                   load[i].first, thread.core);
      if (load[i].first >= 15.0 && busy.size() < 6) {
        busy.push_back(load[i].second);
      }
    }
    std::fputc('\n', csv);
    std::fflush(csv);
    if (g_guard) {
      // To the storage each second, so that it survives when the device has to be forced off.
      fdatasync(fileno(csv));
      SyncNewestLog(folder);
      hang.Tick(frames, gpu_busy, csv);
    }

    if (sample) {
      const size_t end = g_ring_end.load(std::memory_order_relaxed);
      if (end - ring_begin > kRing) {
        ring_begin = end - kRing;
      }
      for (; ring_begin < end; ++ring_begin) {
        const Sample& taken = g_ring[ring_begin % kRing];
        const auto thread = threads.find(taken.thread);
        ++counts[(thread == threads.end() ? std::string("?") : thread->second.name) + "/" +
                 std::to_string(taken.thread)][{taken.pc, taken.caller}];
      }
      if (++seconds % 10 == 0) {  // one block for each 10 seconds
        if (FILE* out = std::fopen(samples.c_str(), "ae")) {
          const auto modules = ReadModules();
          std::fprintf(out, "# second %d, %.1f fps\n", seconds, stats.fps);
          for (const auto& [name, places] : counts) {
            std::vector<std::pair<int, std::pair<std::uintptr_t, std::uintptr_t>>> top;
            for (const auto& [place, count] : places) {
              top.emplace_back(count, place);
            }
            std::ranges::sort(top, std::greater{});
            for (size_t i = 0; i < top.size() && i < 400; ++i) {
              std::fprintf(out, "%s,%d,%s,%s\n", name.c_str(), top[i].first,
                           Where(modules, top[i].second.first).c_str(),
                           Where(modules, top[i].second.second).c_str());
            }
          }
          std::fclose(out);
        }
        counts.clear();
      }
    }
    before = std::move(threads);
  }
  std::fclose(csv);
}

}  // namespace

void SetDrawEvery(int frames) {
  g_draw_every = frames;
}

void ShowFps(bool show) {
  g_show_fps = show;
}

void AddFpsOverlay(rex::ui::IUISystem& ui) {
  const rex::ui::OverlayConfig config = {
      "fps", {}, [](rex::ui::IUISystem&) -> std::unique_ptr<rex::ui::IDialog> {
        return std::make_unique<FpsOverlay>();
      }};
  if (auto added = ui.AddOverlays({&config, 1}); !added) {
    REXLOG_WARN("No frame rate display, {}", added.error().message);
    return;
  }
  ui.ShowOverlay("fps", true);
}

void EndBeforeDeviceFreezes() {
  g_guard = true;
}

void Start(const std::filesystem::path& folder, bool sample, const std::string& note) {
  if (!g_running.exchange(true)) {
    g_recorder = std::thread(Record, folder, sample, note);
  }
}

void Stop() {
  if (g_running.exchange(false)) {
    g_recorder.join();
  }
}

}  // namespace perf
