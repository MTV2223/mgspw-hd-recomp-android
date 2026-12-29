// Puts the threads that make the frame on the fast cores of a phone chip.
#pragma once

namespace threads {

/** Keeps the calling thread off the slow cores. Does nothing on a PC. */
void UseFastCores();

/**
 * Gives the thread that turns the game's draws into GPU work the fastest core and a high priority.
 * Call once, before the game starts. It waits in the background for the thread to appear.
 */
void FavorCommandThread();

/**
 * For the wait of an engine whose idle threads ask for work without a pause. The console has a
 * core for each of them, here they take cores and power from the threads that make the frame.
 * Call it instead of yielding: it yields at first and then sleeps, longer as the wait goes on.
 */
void IdleWait();

}  // namespace threads
