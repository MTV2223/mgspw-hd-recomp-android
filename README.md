# MGS Peace Walker HD Recomp for Android

Metal Gear Solid: Peace Walker from the Xbox 360 HD Collection, recompiled to run natively on Android. Not
an emulator: the game's program is translated to ARM code ahead of time, with the
[ReXGlue](https://github.com/rexglue/rexglue-sdk) recompiler.

**The game is playable from start to finish.**

**[Download the app](https://github.com/MTV2223/mgspw-hd-recomp-android/releases)** ·
**[Report a bug](https://github.com/MTV2223/mgspw-hd-recomp-android/issues/new/choose)**

| Game | Status |
| --- | --- |
| [Metal Gear Solid 2: Sons of Liberty](https://github.com/MTV2223/mgs2-hd-recomp-android) | Playable from start to finish |
| [Metal Gear Solid 3: Snake Eater](https://github.com/MTV2223/mgs3-hd-recomp-android) | Playable from start to finish |
| Metal Gear Solid: Peace Walker | Playable from start to finish, here |
| [Metal Gear Solid V: Ground Zeroes](https://github.com/MTV2223/mgsgz-recomp-android) | Early test version |

**The app has no game files and no game code.** It reads your own disc and builds the game on your device,
once. It is a fan project, not made or supported by Konami. Please do not ask for or share disc images.

## What to expect

- **Playable from start to finish.**
- Tested on one device so far: Retroid Pocket 6 (Snapdragon 8 Gen 2). The shooting range and the first
  mission run at 60 FPS at 1080p. Something wrong in a
  later part? Please tell us.
- **Multiplayer:** Versus Ops works over the internet and on the same Wi-Fi. It is new, and only matches between two
  players have been tested so far. Nobody has tried co-op missions yet.
- Needs Android 11 or newer, 64 bit. Android 11 and 12 are new and untested, so please tell us
  how it goes. Snapdragon with an Adreno 6xx or 7xx GPU is recommended, because the app includes the Turnip driver by Mr_Purple_666 for it. Other GPUs are untested.
- Best with a gamepad, built in or connected. Without one, touch controls show on the screen.

## What you need

- Your own dump of **MGS HD Collection disc 2** for Xbox 360, as an ISO. It must be the version with
  title 4B4E083C, version 0.0.0.9. The app checks this first. MGS2 and MGS3 are on disc 1, which does not work here.
- About 0.7 GB of free space on the device while the game is built, besides the ISO.

## Install and play

1. Download `MGSPW-HD-Recomp-App-v0.15.apk` from the [releases](https://github.com/MTV2223/mgspw-hd-recomp-android/releases)
   and install it.
2. Copy your ISO to the device. Open the app and tap **Choose your disc**.
3. Tap **Build the game** and wait until it says **Play**. This happens once. It keeps all cores busy for some
   minutes, so the device gets warm.
4. In the game, **Back** opens the quick menu, with the settings below and Quit.

Keep the ISO on the device, the game reads its data from there.

**Free up space:** this row on the start screen trims your disc image. It makes a copy of about 4.3 GB that has only this
game, instead of 8.7 GB. It needs that much free space while it copies. When the copy is checked, the game uses it, and
you can delete the full image from the device. The game does not have to be built again. On a PC,
`python tools/trim_disc.py mgspw disc2.iso "Peace Walker only.iso"` does the same.

**Touch controls:** an Xbox gamepad on the screen. It shows by itself when no gamepad is connected. Set it to **Always**
or **Off** on the start screen or in the quick menu. The left stick starts where your thumb lands on the left half, the
right stick on the right half. **MENU** opens the quick menu. Touch controls work together with gyro aiming.

**Graphics:** choose the resolution on the start screen, and 60 or 30 FPS there or in the quick menu.

| Setting | Good for |
| --- | --- |
| 1080p | Snapdragon 8 Gen 2 and faster |
| 900p | the same devices, for the heaviest scenes |
| 720p, or 720p sharpened to 1080p | most devices |
| 540p, sharpened to 720p | slower devices |

30 FPS is not slow motion: the game keeps its full speed and only every second picture is drawn. That is about half
the work for the graphics chip, so it helps slower devices and saves battery.

**Gyro aiming:** press **Back** in the game and turn on **Gyro aiming**. Move the device while you aim, also together
with the stick. **Gyro sensitivity** goes from 50% to 300%. It is off at first.

**D-pad stealth walk:** also in the quick menu, off at first. The D-pad then moves Snake at the slow, quiet walk, as in
MGS3. It keeps its own functions in menus, with LB or RB held to choose items, and with LT held to aim and zoom. For
the action on up and crouching on down use the face buttons.

**Questions of the game:** such as whether to overwrite a save. Tap an answer, or choose it with the D-pad or the left
stick and press A.

**Multiplayer (Versus Ops):**

1. Press **Play**. The first time, the app asks for your online name. Others see it, so do not use your real one.
2. In the game, go to Mother Base and choose Versus Ops.
3. Host a match, or find one with Host Search. A match is there only while somebody hosts it, so host one yourself if the
   list is empty.

Everyone needs their own disc and the newest version of the app. **Online play** on the start screen has more choices:

In the game, Domestic and Global find the same matches from all countries. Friends Only hides a match.

| Choice | Who you meet |
| --- | --- |
| Public | everybody who chooses Public. This is the start setting. **Public lobby** shows how many are there now |
| Private, with a room code | only people with your code, up to 8. **Send room code** shares it |
| Same Wi-Fi | players in your own network, without a server |
| Off | nobody |

Public and private games go through a small server, so players do not see each other's internet address. It passes the game's
packets on and does not store names, codes or addresses. You are on it only while you are in Versus Ops and up to two
minutes after. Its program is `server/relay.py`. There is no way yet to block a player, so use a private room if somebody
bothers you.

The screen with the list of players runs at 20 FPS. That is how the game was made, the match itself runs at 60.

**Game art:** the picture on the start screen is on your own disc. The app reads it when you choose the disc.

**Home screen icon** puts an icon with that picture on your home screen. The app itself has no pictures of the game. If you
do not want the first icon there any more, hold it and choose Remove. Do not choose Uninstall, which deletes the game.

**Skip intro logos:** on the start screen, off at first. The game goes straight to the title animation. The save notice and the legal text before it stay.

**Updating:** install the new version over the old one. Your saves and the built game stay, and most updates take
only seconds.

**News:** the start screen shows messages from [live/messages.txt](live/messages.txt) and tells you when a new version is
out. For that, the app reads this GitHub page when you open it. It sends no data about you, but GitHub sees
your internet address, as with any page.

## Report a bug

1. In the app, leave **Test log** on Basic and play until it happens.
2. Go back to the start screen and choose **Share logs**. The ZIP is also saved in Download. It has your
   device model, Android version, driver, the name of your disc file and performance numbers.
3. Open an issue here with the ZIP, where in the game it happened, and a picture or video if you can.

If the game looks wrong, also try with **Fast graphics** off and tell us whether that changes it.

## Known problems

- The game slows down with the frame rate where it is below 60.
- Please tell us if a movie is black or silent.

## More native ports

Looking for more games that run natively on Android handhelds? See [Recompa](https://recompa.app/), a free and
open source launcher and catalog of ports. This project is not in its catalog yet.

## Credits

[ReXGlue SDK](https://github.com/rexglue/rexglue-sdk) by Tom Clay, built on the work of the
[Xenia](https://xenia.jp) project. Turnip is part of [Mesa](https://mesa3d.org), built by Mr_Purple_666.
[libadrenotools](https://github.com/bylaws/libadrenotools) by Billy Laws. The MetalGearSolidHDiOS project
documented several of the game's problems. All licenses: `common/android/assets/licenses.txt`.

The compiler in the app is the Clang of [Zig](https://ziglang.org), unchanged.

## The source

`mgspw/` has the fixes for this game, `common/` the app and what all the games share, `tools/app/` the scripts that
pack the app. The SDK is ReXGlue 0.16.0 with the changes in `patches/`: apply them to the v0.16.0 source, the sdl3 one
in `thirdparty/sdl3`. The xma one is already in the large one.
