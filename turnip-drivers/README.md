# Thor Turnip v27.0.0-R4-patch

Mesa Turnip Vulkan driver for the AYN Thor's Adreno 740 (Snapdragon 8 Gen 2, Android 13), packaged as an AdrenoTools zip. It follows StevenMXZ's [Adreno-Tools-Drivers](https://github.com/StevenMXZ/Adreno-Tools-Drivers) release [v27.0.0-R4-patch](https://github.com/StevenMXZ/Adreno-Tools-Drivers/releases/tag/v27.0.0-R4-patch) (2026-12-13).

| Zip the build writes | Name in apps | What it is |
|---|---|---|
| `out/thor/Thor_Standard_Turnip_v27.0.0-R4-patch.zip` | Thor Standard - Turnip v27.0.0-R4-patch | Thor build of that A7xx release |

The zips already in `releases/` are the 2026-11-11 v39 builds.

## Install

Import the zip in any app that loads AdrenoTools custom drivers, such as emulators and ports with a "GPU driver" option. The standard system driver is the safe fallback, so switch back to it if a game misbehaves.

## What's Thor-specific

- **Release:** tag `v27.0.0-R4-patch`, commit `1d4a3f29eb40`. The upstream asset is `Turnip_v27.0.0-R4-patch.zip` (Vulkan 1.4.370, `Mesa 27.0.0-devel (git-dbfb907dbf)`). It is the newest release, and nothing newer was published after 2026-12-13.
- **Mesa source:** commit `dbfb907dbf` (full `dbfb907dbf0dcc32f49434c7d4d1ba81876ad280`). That tree lists the Thor GPU as `FD740` / chip `0x43050a01`, on `a7xx_gen2`.
- **Recipe patches:** `patches/a7xx/0002-mr45752-a7xx-gen1-fixes.patch` and `patches/a7xx/0003-re-engine-a6xx-a7xx-gen1.patch`. They add flags on a7xx gen1 (Adreno 725 and 730). The 740 does not select that block, and gen2 already has 64-bit SSBO atomics, so those fixes stay off. NDK r29 edits are in [`thor_recipe.py`](thor_recipe.py), ported from GNU sed so they run on macOS.
- **Left out:** `patches/a7xx/0001` (OneUI UBWC hint), because upstream Mesa already matches the A740 Vulkan blob (V@0676.53). The Android 16 / Adreno 8xx gralloc scripts are left out too. This release scopes mesh shaders to A8xx, so there is no mesh-shader Thor package.
- **Toolchain:** compiled against Android API 33 (the Thor's Android 13), so the driver can't need newer system libraries. It uses `-Dplatform-sdk-version=36`, the same level as the release.
- **CPU flags:** `-march=armv8.6-a+crypto+fp16+fp16fml -mtune=cortex-a715`. All eight Thor cores support ARMv8.6 (no SVE).

## Build

```sh
VARIANT=thor ./build_thor_turnip.sh
PACKAGE_ONLY=1 VARIANT=thor ./build_thor_turnip.sh   # re-zip without recompiling
```

The script prints `Resolved target release: v27.0.0-R4-patch (Adreno 740)` before it compiles. Each build takes about 2 minutes on an M4 Mac. The script expects, next to itself:

- `mesa/`: a clone of https://gitlab.freedesktop.org/mesa/mesa. The script makes a worktree at the pinned commit.
- `upstream/rel/`: the StevenMXZ tree at tag `v27.0.0-R4-patch`, commit `1d4a3f29eb40`.
- `android-ndk-r29/`: the Android NDK r29 (macOS).
- `venv/`: a Python 3.12 virtualenv with meson, ninja, mako, pyyaml and packaging.
- `tools/bison/`: bison 3.8; macOS's bison 2.3 is too old.
- `tools/glslang/`: glslangValidator, which Turnip's ray-tracing shaders need.

The output zip and its `meta.json` go to `out/thor/`.

## Test harness

`test/vktest.c` loads a driver straight through its Android HAL entry point, the way AdrenoTools does, and checks device info, compute, subgroup operations, a triangle draw, and mesh and task+mesh draws. It doesn't need root.

```sh
$NDK/toolchains/llvm/prebuilt/darwin-x86_64/bin/aarch64-linux-android33-clang \
  -I mesa/include -I mesa/include/android_stub test/vktest.c -ldl -o test/vktest
adb push test/vktest libvulkan_freedreno.so /data/local/tmp/
adb shell 'cd /data/local/tmp && ./vktest ./libvulkan_freedreno.so'
```

The shaders live in `test/shaders/`. They're compiled into `test/shaders.h` with `glslangValidator --target-env vulkan1.3 --vn spv_<name>`.

## License

Mesa is MIT-licensed. The recipe and patches are StevenMXZ's.

## History

- **2026-11-11:** Standard and Mesh Shaders builds from the v39 recipe (Mesa `2648b2059f`). Both passed `test/vktest.c` on the Thor, as did the official v39 A7xx build. Those zips are `releases/Thor_Standard_Turnip_v39.zip` and `releases/Thor_MeshShaders_Turnip_v39.zip`.
- **2026-12-29:** Packaging retargeted to `v27.0.0-R4-patch`. The mesh-shader package is not part of this release for the 740.
