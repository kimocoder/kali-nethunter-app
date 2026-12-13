# NetHunter App (for Android)

This is the next-gen [Kali NetHunter application](http://store.nethunter.com/packages/com.offsec.nethunter/), which acts as an installer, updater, and interface for the [Kali Linux chroot](https://gitlab.com/kalilinux/nethunter/build-scripts/kali-nethunter-rootfs).

## Setting up Android Studio

You may want to build a version of the Kali NetHunter application for testing or own peace of mind. Here's a quick guide to getting started.

Download [Android Studio](https://developer.android.com/studio) — the project builds with Gradle 8.x / AGP 8.9.3, so use a bundled JDK 17.

Checkout the project from version control -> Git =>

```plaintext
Gitlab Repository Url: https://gitlab.com/kalilinux/nethunter/apps/kali-nethunter-app.git
Parent Directory: [where you want to store files]
Directory Name:[nethunter-app]
```

Let Gradle sync (File > Sync Project with Gradle Files on first launch). The SDK requirements come from `build.gradle`: compileSdk 34 (install "Android 14 (API 34)" via SDK Manager plus current SDK Platform-tools and Build-tools); the app itself runs from minSdk 21 up. The native library builds through CMake/NDK for `arm64-v8a`, `armeabi-v7a`, `x86_64`, and `x86`.

## Building

From the repository root:

```sh
./gradlew assembleDebug --console=plain
```

The APK is generated at `build/outputs/apk/debug/` (named after your checkout directory, e.g. `kali-nethunter-app-debug.apk`). In Android Studio the same thing is Build > Build APK(s). The build compiles with `-Werror` — the tree is warning-free, keep it that way. Lint and the Robolectric unit tests (they run on the JVM with a stubbed `su`, no device needed):

```sh
./gradlew lintDebug --console=plain
./gradlew testDebugUnitTest --console=plain
```

## Running your application

If your device is connected to your computer then you can click Run > Run 'nethunter app' then click on your device. The emulator is not going to give you accurate results (no root, no chroot) so it's best to test on the device.

## Design system & components

The app's UI follows the "Hi-Tech" design system: one accent, hairlines instead of elevation, sharp buttons, monospace for machine text, and state that comes from real probes instead of button labels. Read [docs/design-system.md](docs/design-system.md) before writing layouts or screens — it covers the color/type tokens (`res/values/` vs `res/values-night/`), the shared components in `src/com/offsec/nethunter/components/` (each with XML + API), the root command layer in `src/com/offsec/nethunter/command/`, and a checklist for adding a new tool screen. The **Component gallery** item in the drawer shows every component live; hold new work against it. The full law lives in this document; the watch-twin rule (round screens keep the same view ids and types as their phone twins) is enforced by `tools/watch_twin_check.py`.

## Documentation

- [docs/design-system.md](docs/design-system.md) — tokens, components, command layer, screen patterns
- [docs/wifi-module.md](docs/wifi-module.md) — the DeAuth/Wi-Fi module, capture validation, OnlineHashCrack uploads
- `src/com/offsec/nethunter/components/README.md`, `src/com/offsec/nethunter/command/README.md` — in-tree API references
- [tools/README.md](tools/README.md) — repo hygiene scripts (dead-resource scan/prune, watch-twin contract check)

## Structure of Application

A brief rundown of the files and folders:

```plaintext
AndroidManifest.xml     <-- Permissions, activities, services
build.gradle            <-- Gradle build (viewBinding on, Robolectric tests)
CMakeLists.txt          <-- Native library (libnative-lib.so)
src
  com.offsec.nethunter  <-- Application source
    components          <-- Shared Tech UI components (+ ComponentGalleryFragment)
    command             <-- RootCommand, ServiceProbe, CommandConsoleBuffer
    service, utils      <-- Boot services, paths, shell execution, WatchUi
    wifi                <-- DeAuth/Wi-Fi module (see docs/wifi-module.md)
  test                  <-- Robolectric unit tests (JVM, stubbed su)
res
  layout, layout-watch  <-- Phone layouts + round-screen twins (same ids!)
  values, values-night  <-- Light/dark color tokens (same names)
  values-de/es/fr/ru    <-- Translations
assets
  etc/init.d            <-- Startup scripts
  scripts               <-- Launches chroot (bootkali), checks services
  nh_files              <-- Copied to sdcard: configs, duckyscripts, modules
docs                    <-- Contributor docs; design-system.md is the design law (Hi-Tech)
tools                   <-- Hygiene scripts + pmkid-helper
```
