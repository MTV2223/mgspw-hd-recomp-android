// The gamepad on its way to the game. The app sets the player's choices, the game's hooks use them.
#pragma once

#include <cstdint>

namespace pad {

/** Called when the game reads the gamepad for the player. Tells play from menus. */
void InPlay();

/**
 * Changes what XInputGetState returned, in the game's memory. With the choice "D-pad stealth walk"
 * and in play, the D-pad becomes a light tilt of the left stick. While one of `keep_buttons` or, if
 * asked, the left or right trigger is held, the D-pad keeps its own functions.
 */
void Apply(uint8_t* state, int tilt, uint16_t keep_buttons, bool keep_left, bool keep_right);

}  // namespace pad
