#include "prompts.h"

#include <array>
#include <atomic>
#include <cstdio>
#include <cstdlib>
#include <string>
#include <vector>

#include <rex/ui/style.h>
#include <rex/ui/ui_system.h>

static std::atomic<rex::ui::IUISystem*> g_ui{nullptr};

void prompts::SetUp(rex::ui::IUISystem& ui) {
  using rex::ui::Color;
  g_ui = &ui;
#ifdef __ANDROID__
  ui.GetStyle().prompt_font = "/system/fonts/Roboto-Regular.ttf";
#else
  if (const char* font = std::getenv("MGS2_PROMPT_FONT")) {
    ui.GetStyle().prompt_font = font;
  }
#endif
#ifdef MGS2_AUDIO_DUMP  // test build: a question at the start
  if (const char* text = std::getenv("MGS2_TEST_PROMPT")) {
    const bool is_long = text[0] == 'L';
    ui.ShowPrompt({.title = is_long ? "A longer title for a question that does not fit into one line" : "Overwrite save data",
                   .body = is_long ? "This one has long answers, so they are below each other. It also has more than one line of text, "
                                     "as some of the console's messages do."
                                   : "Save data already exists. Do you want to overwrite it?",
                   .buttons = is_long ? std::vector<std::string>{"Continue without saving anything", "Choose another storage device", "Cancel"}
                                      : std::vector<std::string>{"Yes", "No"},
                   .default_button = is_long ? 0u : 1u},
                  [](rex::ui::PromptResult result) {
                    std::fprintf(stderr, "PROMPT canceled %d button %u\n", result.canceled, result.button);
                  });
  }
#endif
  // The colors of the start screen, as in the game's game.json: from dark to light, 4 is the accent.
  std::array<unsigned, 7> rgb{};
  const char* colors = std::getenv("MGS2_COLORS");
  if (!colors || std::sscanf(colors, "%x,%x,%x,%x,%x,%x,%x", &rgb[0], &rgb[1], &rgb[2], &rgb[3],
                             &rgb[4], &rgb[5], &rgb[6]) != 7) {
    return;
  }
  const auto color = [&rgb](int index, float alpha = 1) { return Color::FromRGB8(rgb[index], alpha); };
  rex::ui::Palette& palette = ui.GetStyle().palette;
  palette.accent = color(3);
  palette.button_alpha = 1;
  palette.accent_hovered = color(4);
  palette.accent_active = color(4, 0.6f);
  palette.panel = color(0);
  palette.panel_popup = color(1, 0.98f);
  palette.text = color(6);
  palette.text_disabled = color(5);
  palette.border = color(4);
  palette.overlay_dim = color(0, 0.6f);
  palette.controls.frame = color(3, 0.6f);
  palette.controls.selection = color(4, 0.35f);
}

#ifdef __ANDROID__
#include <jni.h>

/** The touch controls let taps through to the question. */
extern "C" JNIEXPORT jboolean JNICALL Java_com_mgshd_recomp_GameActivity_nativeIsPromptShown(
    JNIEnv*, jclass) {
  auto* ui = g_ui.load();
  return ui && ui->IsPromptShown();
}
#endif
