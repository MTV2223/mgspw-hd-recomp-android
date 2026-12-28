// Movement of the device, for aiming. The app adds it, the game's hooks take it.
#pragma once

namespace gyro {

struct Turn {
  /** In radians. Left and up are positive. */
  float yaw, pitch;
};

/** From any thread. */
void Add(Turn turn);

/**
 * Returns what was added since the last call. Called in every frame that aims. The first call after
 * a while returns nothing, so that earlier movement does not count.
 */
Turn Take();

}  // namespace gyro
