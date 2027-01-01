# tiledroid

**Early test version.** Windows 10 Mobile (build 15063) in an ordinary Android app. No root, no flashing.

The engine, touch, buttons and save/continue were tested on a PC with a free test system. **How far Windows 10 Mobile gets inside this app is not known yet.** On a Pixel 10 Pro, its kernel started and ran for 11 minutes in Debian's QEMU with nearly the same settings, but the screen stopped changing after 14 seconds. [Another project](https://github.com/Hy1Liv/UTM) reached the Start screen of the older build 14393 with similar QEMU hardware on a PC.

## What it is
Microsoft's own phone emulator uses an x86 disk, not a Lumia image. The app runs that disk in QEMU on a virtual PC. An ARM phone has to translate every instruction, so expect a very slow first start. "Save and close" stores the running phone, so later starts skip it.

- Needs a 64-bit ARM phone with Android 10 or newer and about 6 GB of free space.
- No sound, internet, camera or calls inside the guest.
- The app has its own name, icon and look; nothing in it comes from Microsoft.

## The disk
Not included: Microsoft's licence applies to it. On a Linux PC:

    sudo apt install cabextract msitools
    python3 get-image.py

This gets the emulator from Microsoft's server and joins its 27 pieces into `flash.vhd`. Copy that file to the phone and pick it in the app. The app never writes to it; all changes go to a separate file, so Reset is instant.

## Details panel
While Windows runs, a panel says in its first line whether Windows is working, loading from the disk, idle, or has done nothing for a while. Below that: the stage, how long the screen has stayed the same, processor and disk load, the last file read, the programs running now and those that have taken longest, and when each program first appeared. The menu (⋯) hides the panel or copies everything, with the folders that were read most.

- File names come from the file tables of the disk you added. Files that Windows wrote later have no name here.
- Program names are read from the guest's memory by looking for Windows' own process records. If a build stores them differently, the names stay empty and the rest still works.
- "Copy details" also lists the places in Windows' files where the processor spent most of its time, with the first bytes of the code found there. It contains no documents, messages or input, but read it before you share it.
- What happens in between two looks (20 a second) can be missed.

## Native work
Windows here is x86 and the phone is ARM, so its code cannot run directly the way ARM programs can. What can run directly is work that the engine recognises. So far: copying and filling memory with the processor's repeat instructions (`target/i386/tcg/native.c`). Everything else is translated.

## Settings to try
- **Screen, 720 × 1280**: changes the virtual video BIOS so that Windows gets an upright screen. Go back if it does not start.
- **Touch, Touchpad**: uses a PS/2 mouse instead of a USB tablet.

## Build
1. `ANDROID_NDK=/path/to/ndk engine/build.sh` builds QEMU 11.1.0 with `engine/qemu-11.1.0-tiledroid.patch`.
2. Set `sdk.dir` in `local.properties`, then `./gradlew assembleRelease`. Without your own key the APK gets the debug key: fine for testing, not for publishing.

`./publish.sh` creates the repository and a signing key and pushes the tag. GitHub Actions then builds the engine and the signed APK from this source.

`engine/tiledroid.profdata` tells the compiler which parts of the engine are busy. It was recorded with a small Linux guest, not with Windows. To record a new one, build with `-fprofile-generate`, run a guest, and merge the result with `llvm-profdata`.

## Licences
`libqemu.so` and `libqemuimg.so` are QEMU, GPL-2.0, and statically link glib (LGPL-2.1), libffi (MIT), PCRE2 (BSD) and proxy-libintl (LGPL-2.0). The app starts them as separate programs. The texts are in `assets/licenses`; every release carries the full engine source.

The code was written with Claude (AI). Not connected to Microsoft. Windows is a trademark of Microsoft.
