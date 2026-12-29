#include "threads.h"

#include <dirent.h>
#include <sched.h>
#include <sys/prctl.h>
#include <sys/resource.h>

#include <algorithm>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <string>
#include <thread>
#include <vector>

namespace threads {
namespace {

using Clock = std::chrono::steady_clock;
using namespace std::chrono_literals;

/** The highest clock of each core in kHz. Empty when unknown. */
const std::vector<long>& CoreClocks() {
  static const std::vector<long> clocks = [] {
    std::vector<long> found;
#if defined(__ANDROID__)
    for (int core = 0; core < 16; ++core) {
      const std::string path =
          "/sys/devices/system/cpu/cpu" + std::to_string(core) + "/cpufreq/cpuinfo_max_freq";
      FILE* file = std::fopen(path.c_str(), "re");
      if (!file) {
        break;
      }
      long clock = 0;
      if (std::fscanf(file, "%ld", &clock) != 1) {
        clock = 0;
      }
      std::fclose(file);
      found.push_back(clock);
    }
#endif
    return found;
  }();
  return clocks;
}

/** Allows only the cores of the fastest kind, or all but those of the slowest kind. */
void Restrict(int thread, bool fastest_only) {
  const auto& clocks = CoreClocks();
  if (clocks.empty()) {
    return;
  }
  const auto [slowest, fastest] = std::ranges::minmax(clocks);
  if (slowest == fastest) {
    return;
  }
  cpu_set_t cores;
  CPU_ZERO(&cores);
  for (size_t core = 0; core < clocks.size(); ++core) {
    if (fastest_only ? clocks[core] == fastest : clocks[core] != slowest) {
      CPU_SET(core, &cores);
    }
  }
  sched_setaffinity(thread, sizeof(cores), &cores);
}

constexpr int kCommandThreadNice = -4;

/**
 * Threads that the command thread creates, such as those that build pipelines, inherit its core and
 * priority. All of them on that one core made loading slow. This gives them all
 * but the slow cores.
 */
void ReleaseHeirs(int command_thread) {
  const auto& clocks = CoreClocks();
  if (clocks.empty()) {
    return;
  }
  const auto [slowest, fastest] = std::ranges::minmax(clocks);
  // The picture waits for the pipelines they build, and a slow core takes 3 times as long.
  cpu_set_t others;
  CPU_ZERO(&others);
  for (size_t core = 0; core < clocks.size(); ++core) {
    if (clocks[core] != slowest) {
      CPU_SET(core, &others);
    }
  }
  DIR* folder = opendir("/proc/self/task");
  if (!folder || CPU_COUNT(&others) == 0) {
    if (folder) {
      closedir(folder);
    }
    return;
  }
  while (const dirent* entry = readdir(folder)) {
    const int thread = std::atoi(entry->d_name);
    cpu_set_t cores;
    CPU_ZERO(&cores);
    if (thread <= 0 || thread == command_thread ||
        sched_getaffinity(thread, sizeof(cores), &cores) != 0) {
      continue;
    }
    bool only_fastest = true;
    for (size_t core = 0; core < clocks.size(); ++core) {
      only_fastest = only_fastest && (!CPU_ISSET(core, &cores) || clocks[core] == fastest);
    }
    if (only_fastest) {
      sched_setaffinity(thread, sizeof(others), &others);
      setpriority(PRIO_PROCESS, static_cast<id_t>(thread), 0);
    }
  }
  closedir(folder);
}

/** The id of the thread with this start of its name, or 0. */
int FindThread(const std::string& name) {
  DIR* folder = opendir("/proc/self/task");
  if (!folder) {
    return 0;
  }
  int found = 0;
  while (const dirent* entry = readdir(folder)) {
    char text[32] = {};
    if (FILE* file =
            std::fopen(("/proc/self/task/" + std::string(entry->d_name) + "/comm").c_str(), "re")) {
      if (std::fgets(text, sizeof(text), file) && std::string(text).starts_with(name)) {
        found = std::atoi(entry->d_name);
      }
      std::fclose(file);
    }
    if (found) {
      break;
    }
  }
  closedir(folder);
  return found;
}

}  // namespace

void UseFastCores() { Restrict(0, false); }

void FavorCommandThread() {
  std::thread([] {
    int thread = 0;
    for (int i = 0; i < 300 && !thread; ++i) {
      std::this_thread::sleep_for(200ms);
      thread = FindThread("GPU Commands");
    }
    if (!thread) {
      return;
    }
    setpriority(PRIO_PROCESS, static_cast<id_t>(thread), kCommandThreadNice);
    // Android may move threads when the app comes back to the front, so this repeats.
    for (int i = 0;; ++i) {
      if (i % 10 == 0) {
        Restrict(thread, true);
      }
      ReleaseHeirs(thread);
      std::this_thread::sleep_for(500ms);
    }
  }).detach();
}

void IdleWait() {
  thread_local Clock::time_point idle_since, last;
  thread_local bool placed = false;
  if (!placed) {
    placed = true;
    prctl(PR_SET_TIMERSLACK, 5000);
    UseFastCores();
  }
  const auto now = Clock::now();
  if (now - last > 20us) {  // it did some work since the last call
    idle_since = now;
  }
  if (const auto idle = now - idle_since; idle < 30us) {
    std::this_thread::yield();
  } else {
    std::this_thread::sleep_for(idle < 2ms ? 80us : 250us);
  }
  last = Clock::now();
}

}  // namespace threads
