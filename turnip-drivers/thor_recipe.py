#!/usr/bin/env python3
"""Android/NDK r29 edits from the StevenMXZ v27.0.0-R4-patch recipe (build_turnip.sh at
1d4a3f29eb40), ported from GNU sed to Python so they behave the same on macOS.
Run from the Mesa source root."""
import pathlib
import re
import sys


def edit(path, fn, label, quiet_noop=False):
    p = pathlib.Path(path)
    if not p.exists():
        print(f"missing  {label} ({path})")
        return False
    old = p.read_text()
    new = fn(old)
    if new != old:
        p.write_text(new)
        print(f"changed  {label} ({path})")
    elif not quiet_noop:
        print(f"no-op    {label} ({path})")
    return new != old


def main():
    # Android/NDK r29 fixes.
    edit("include/android_stub/cutils/native_handle.h",
         lambda s: s.replace("typedef const native_handle_t* buffer_handle_t;", "typedef void* buffer_handle_t;"),
         "buffer_handle_t as void*")
    edit("src/util/u_gralloc/u_gralloc_fallback.c",
         lambda s: s.replace(", hnd->handle", ", (void *)hnd->handle"),
         "cast hnd->handle")
    edit("src/vulkan/runtime/vk_android.c",
         lambda s: re.sub(r"([a-z_]+)->handle->", r"((const native_handle_t *)\1->handle)->", s),
         "cast ->handle-> to native_handle_t")
    edit("meson.build",
         lambda s: "".join(l for l in s.splitlines(True) if "-Werror=gnu-empty-initializer" not in l),
         "drop -Werror=gnu-empty-initializer")

    kgsl = pathlib.Path("src/freedreno/vulkan/tu_knl_kgsl.cc").read_text()
    for needle, what in [("kgsl_syncobj_merge(struct tu_device *device", "1da50a1b syncobj merge"),
                         ("return kgsl_poll_timestamp(device, context_id, timestamp);", "e984ef29 zero-timeout poll")]:
        if needle not in kgsl:
            sys.exit(f"Mesa is missing MR !44838 KGSL fix {what}")
    print("verified MR !44838 KGSL fixes are present")


if __name__ == "__main__":
    main()
