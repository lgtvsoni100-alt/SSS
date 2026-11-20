# SSS InstantX V16

InstantX is an offline Android billing application. This repository contains the editable V16 rebuild in the `instantx` module. The original V15 project was unavailable, so the rebuild uses the supplied V15 APK as a reference for behavior and bundled branding and audio.

## Build and test

Use JDK 17, Android SDK Platform 35, Android Build Tools 35.0.0 and the checked-in Gradle wrapper. Set `ANDROID_HOME` to the SDK directory. From the repository root, run:

```sh
./gradlew :instantx:assembleDebug :instantx:testDebugUnitTest
./gradlew :instantx:connectedDebugAndroidTest
```

The second command requires a connected Android device or emulator on API 26 or later.

For a signed release, supply `INSTANTX_KEYSTORE`, `INSTANTX_KEY_ALIAS`, `INSTANTX_STORE_PASSWORD` and `INSTANTX_KEY_PASSWORD` via your local environment or CI secrets, then run:

```sh
./gradlew :instantx:assembleRelease
```

The release keeps package ID `com.soniscanningsolutions.instantx` and uses version code 19. A build signed with a new key requires a fresh installation. Before changing an installation with existing data, export or back up the data you want to keep. V16 settings and TXT transfers use their own versioned formats. Keep signing keys and passwords outside the repository.

## Rebuild scope

The app includes on-device barcode decoding, fixed-price and measured-item billing, a private ledger, refunds and voids, a receipt grid with reusable profiles, PDF and Android Print Service output, a scientific calculator, private music imports, and settings ZIP transfer. The billing folder uses Android's document picker.

V15 data migration, direct Bluetooth/USB/network printer protocols, incoming print jobs, full Hindi and Marathi translations, and some advanced receipt, discount and archive controls are outside the current build. Check the test results before treating this rebuild as a replacement for V15.
