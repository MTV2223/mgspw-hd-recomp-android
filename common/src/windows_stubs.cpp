// A PC needs neither the recorders nor the choice of cores, which are for phones.
#include "blackbox.h"
#include "perf.h"
#include "threads.h"

#include <thread>

namespace perf {
void AddFpsOverlay(rex::ui::IUISystem&) {}
void SetDrawEvery(int) {}
void ShowFps(bool) {}
void Start(const std::filesystem::path&, bool, const std::string&) {}
void Stop() {}
void EndBeforeDeviceFreezes() {}
}  // namespace perf

namespace blackbox {
void Install(const std::filesystem::path&) {}
void Refresh() {}
}  // namespace blackbox

namespace threads {
void UseFastCores() {}
void FavorCommandThread() {}
void IdleWait() { std::this_thread::yield(); }
}  // namespace threads
