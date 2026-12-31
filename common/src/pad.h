// The gamepad on its way to the game. The app sets the player's choices, the game's hooks use them.
#pragma once

#include <cstdint>

namespace pad {

/** Called when the game reads the gamepad for the player. Tells play from menus. */
void InPlay();

/** Taps Start again and again while on, as a player does who does not want to see the logos. */
void TapStart(bool on);

/**
 * What the touch controls hold, from any thread: buttons in the low 16 bits, then the left and the
 * right trigger. A stick has x in the low 16 bits and y above.
 */
void Touch(uint32_t buttons, uint32_t left, uint32_t right);

/**
 * Adds the touch controls to what XInputGetState returned, in the game's memory. Then, with the
 * choice "D-pad stealth walk" and in play, the D-pad becomes a light tilt of the left stick. While
 * one of `keep_buttons` or, if asked, the left or right trigger is held, the D-pad keeps its own
 * functions.
 */
void Apply(uint8_t* state, int tilt, uint16_t keep_buttons, bool keep_left, bool keep_right);

}  // namespace pad
