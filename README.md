# UT2004-Android

**Unofficial** native Android build of **Unreal Tournament 2004** for ARM64 handhelds and phones, tested on the
**AYN Odin 2 Portal**. The engine is compiled for Android with the NDK (SDL2 + GL4ES + OpenAL Soft): no emulation, no
Linux environment inside the app.

> [!IMPORTANT]
> You need **your own copy of Unreal Tournament 2004**. The app contains **no game files** (maps, textures, sounds,
> packages). Point it to the folder of your installation (PC, DVD, GOG…): the one that holds `System`, `Maps`,
> `Textures`…

## Features

- **Game files**: on first launch, choose the game folder and install it into the app's own folder in **internal
  memory** (fast) or on the **SD card**, or play from a folder in place (all files access). The location is remembered.
  A game found in `ROMS/PC/UT2004` of a volume is recognised by itself.
- **Direct start**: once the game files are there, the game starts by itself after a few seconds. A touch, a key or a pad
  button during that delay opens the settings instead; long-press on the icon → *Settings* does too.
- **Settings menu in game**: **Select + Start** with a controller, or the gear at the top right by touch. Display
  (FPS counter), controls (touch move stick), comfort (gyro aiming), game (language, quit), game data.
- **Touch controls** that hide as soon as a controller is used and come back at the first touch of the screen.
- **Game language**: the languages the game folder has texts for; *Automatic* follows Android's language (English when
  the game does not have it).
- **FPS counter**: small translucent black plate, white text, the frames the engine really draws per second. Drag it
  anywhere with a finger; its place and its state are kept for the next starts.
- Gyro aiming, Bluetooth and built-in controllers, LAN play.

## Install

Download `UT2004-<build>.apk` from [Releases](../../releases) (the version is the build number) and install it, then
start **Unreal Tournament 2004** and choose your game folder.

## Build

```powershell
./engine/build-apk.ps1        # arm64-v8a, signed with the key named by the ueAndroidSigning property if present
```

Needs Android Studio's JDK, the Android SDK 36, NDK 27.2.12479018 and CMake 3.31.6. Details, layout and the sources the
engine and its libraries come from: [`engine/README-ANDROID.md`](engine/README-ANDROID.md).
Every push that touches `engine/` builds and publishes a release (`.github/workflows/release.yml`).

## Sources and rights

The engine is the Unreal Engine 2.5 source of Unreal Tournament 2004 (Epic Games), as published in
[10-p/engine-ut2004](https://github.com/10-p/engine-ut2004), with SDL2, GL4ES, OpenAL Soft and the other libraries
listed in [`engine/README-ANDROID.md`](engine/README-ANDROID.md). Epic Games keeps all rights on Unreal Tournament 2004
and its code. This project is not affiliated with Epic Games.

The previous proot-based app (OldUnreal's Linux patch in a small Debian environment) is kept in [`android/`](android/).
