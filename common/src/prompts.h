// The questions that the console would ask, such as whether to overwrite a save, drawn over the game.
#pragma once

namespace rex::ui {
class IUISystem;
}

namespace prompts {

/** Gives them the colors of the app and a readable font. Call once the app has started. */
void SetUp(rex::ui::IUISystem& ui);

}  // namespace prompts
