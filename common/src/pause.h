// Holds the game between two frames, for the pause menu and while the app is in the background.
#pragma once

namespace game_pause {

/** Asks for a pause or ends it. From any thread. */
void Set(bool paused);

/** Called for every frame and every block of sound. Returns when the game may go on. */
void Wait();

}  // namespace game_pause
