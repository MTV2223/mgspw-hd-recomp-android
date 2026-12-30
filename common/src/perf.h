// Frame rate display and a recorder that writes where the time goes, for tuning on a device.
#pragma once

#include <filesystem>
#include <string>

#include <rex/ui/ui_system.h>

namespace perf {

/** Adds the frame rate display, named "fps". Call with the window open. */
void AddFpsOverlay(rex::ui::IUISystem& ui);

/** For a renderer that draws only every n-th frame of the game. From any thread. */
void SetDrawEvery(int frames);

/** Shows or hides it. From any thread. */
void ShowFps(bool show);

/**
 * Writes one line a second to <folder>/perf-<time>.csv until Stop: frame rate, slowest frame, CPU use of
 * the busiest threads, core clocks and GPU load. With `sample`, it also interrupts the busy threads
 * about 200 times a second and writes where they were to <folder>/samples-<time>.csv.
 */
void Start(const std::filesystem::path& folder, bool sample, const std::string& note);
void Stop();

/**
 * For test builds of a game that can freeze the whole device: while it records, the app ends itself
 * when the GPU hangs or the memory runs out, and the logs go to the storage each second.
 */
void EndBeforeDeviceFreezes();

}  // namespace perf
