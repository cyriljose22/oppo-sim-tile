# SIM Switch

English dual-SIM switcher for Android 9+. Turns a physical SIM or eSIM on and off, picks the mobile data SIM,
and swaps between two SIMs in one tap. Works through Shizuku, without root.

- App, home screen widget, and four Quick Settings tiles: SIM A, SIM B, Data SIM, Swap SIMs.
- **Only**: turns that SIM on, moves data to it, then turns the other off. If the new SIM fails to come on,
  the other one is left alone.
- It never turns off the last SIM that is on. Tiles ask for an unlock first on a locked phone.
- No internet permission.

## Status

The APK is built and signed, and the switching logic passes tests against a simulated phone. It has **not** been run
on a real phone. Vendor changes to the telephony services can still break it.

If a switch fails: `adb logcat -s SimSwitch`

## Build

    sudo apt install default-jdk-headless aapt aidl apksigner zipalign dalvik-exchange android-sdk-platform-23
    ./build.sh

The build signs with `signing.keystore`, which is private and not in this repository. Put your copy next to `build.sh`
so that updates install over the old version. Without it, the build makes a new key, and you have to uninstall first.

## Credits

A new implementation, not a copy. The idea comes from [SimTile](https://github.com/ziangxo/SimTile), which has no
licence, so none of its code is used. The approach to data switching follows
[DataSimTile](https://github.com/Mygod/DataSimTile) (Apache-2.0) and to eSIMs
[eSIM Tile](https://github.com/rabbiveesh/esim-tile) (MIT). `vendor/` holds the
[Shizuku API](https://github.com/RikkaApps/Shizuku-API) (MIT), edited to build without lambdas.
Licence texts are in `vendor/`.
