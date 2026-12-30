#!/usr/bin/env bash
# Build librvset_native.so (arm64 Android) with Zig's clang + NDK r25 sysroot.
# Requirements:
#   - pip install ziglang==0.14.1
#   - NDK r25b sysroot extracted at $NDK_SYSROOT (headers + usr/lib/aarch64-linux-android + clang builtins)
#     and a shim include dir forwarding compiler headers (stddef.h etc.) to Zig's lib/include.
# Override: NDK_SYSROOT, NDK_SHIM, CLANG_RT, ZIG.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DOBBY="$ROOT/module/third_party/dobby"
SRC="$ROOT/module/app/src/main/cpp"
OUT="$ROOT/module/build/native"
OBJ="$OUT/obj"

NDK_SYSROOT="${NDK_SYSROOT:-/tmp/ndk/android-ndk-r25b/toolchains/llvm/prebuilt/linux-x86_64/sysroot}"
NDK_SHIM="${NDK_SHIM:-/tmp/ndk/shim/include}"
CLANG_UNWIND="${CLANG_UNWIND:-/tmp/ndk/clangrt/android-ndk-r25b/toolchains/llvm/prebuilt/linux-x86_64/lib64/clang/14.0.6/lib/linux/aarch64/libunwind.a}"
CLANG_RT="${CLANG_RT:-/tmp/ndk/clangrt/android-ndk-r25b/toolchains/llvm/prebuilt/linux-x86_64/lib64/clang/14.0.6/lib/linux/libclang_rt.builtins-aarch64-android.a}"
ZIG="${ZIG:-python3 -m ziglang}"
LIB="$NDK_SYSROOT/usr/lib/aarch64-linux-android"

if [ ! -f "$NDK_SYSROOT/usr/include/stdlib.h" ]; then echo "missing NDK sysroot: $NDK_SYSROOT" >&2; exit 1; fi
if [ ! -f "$NDK_SHIM/stddef.h" ]; then echo "missing shim include dir: $NDK_SHIM" >&2; exit 1; fi

rm -rf "$OBJ" && mkdir -p "$OBJ"
cd "$DOBBY"

CFLAGS=(
  -target aarch64-linux-android.24 -nostdlib -fPIC -O2
  -D__ANDROID_MIN_SDK_VERSION__=24
  -DBUILD_WITH_TRAMPOLINE_ASM -DDOBBY_LOGGING_DISABLE
  -D__DOBBY_BUILD_VERSION__='"rvset-0.3.0"'
  -I. -Iinclude -Isource -Isource/dobby -Iexternal -Iexternal/logging
  -Ibuiltin-plugin -Ibuiltin-plugin/SymbolResolver
  -nostdinc++ -isystem "$NDK_SYSROOT/usr/include/c++/v1"
  -isystem "$NDK_SYSROOT/usr/include"
  -isystem "$NDK_SYSROOT/usr/include/aarch64-linux-android"
  -isystem "$NDK_SHIM"
)
CXXFLAGS=(
  -fno-exceptions -fno-rtti -fno-stack-protector -fvisibility=hidden -fno-common
)

SRCS=(
  source/core/assembler/assembler-arm.cc
  source/core/assembler/assembler-ia32.cc
  source/core/assembler/assembler-x64.cc
  source/core/codegen/codegen-arm.cc
  source/core/codegen/codegen-ia32.cc
  source/InstructionRelocation/arm/InstructionRelocationARM.cc
  source/InstructionRelocation/arm64/InstructionRelocationARM64.cc
  source/InstructionRelocation/x86/InstructionRelocationX86.cc
  source/InstructionRelocation/x86/InstructionRelocationX86Shared.cc
  source/InstructionRelocation/x64/InstructionRelocationX64.cc
  source/InstructionRelocation/x86/x86_insn_decode/x86_insn_decode.c
  source/InterceptRouting/InstrumentRouting/instrument_routing_handler.cpp
  source/InterceptRouting/NearBranchTrampoline/near_trampoline_arm64.cc
  source/TrampolineBridge/Trampoline/trampoline_arm.cc
  source/TrampolineBridge/Trampoline/trampoline_arm64.cc
  source/TrampolineBridge/Trampoline/trampoline_x86.cc
  source/TrampolineBridge/Trampoline/trampoline_x64.cc
  source/TrampolineBridge/ClosureTrampolineBridge/arm/helper_arm.cc
  source/TrampolineBridge/ClosureTrampolineBridge/arm/closure_bridge_arm.cc
  source/TrampolineBridge/ClosureTrampolineBridge/arm/ClosureTrampolineARM.cc
  source/TrampolineBridge/ClosureTrampolineBridge/arm64/helper_arm64.cc
  source/TrampolineBridge/ClosureTrampolineBridge/arm64/closure_bridge_arm64.cc
  source/TrampolineBridge/ClosureTrampolineBridge/arm64/ClosureTrampolineARM64.cc
  source/TrampolineBridge/ClosureTrampolineBridge/x86/helper_x86.cc
  source/TrampolineBridge/ClosureTrampolineBridge/x86/closure_bridge_x86.cc
  source/TrampolineBridge/ClosureTrampolineBridge/x86/ClosureTrampolineX86.cc
  source/TrampolineBridge/ClosureTrampolineBridge/x64/helper_x64.cc
  source/TrampolineBridge/ClosureTrampolineBridge/x64/closure_bridge_x64.cc
  source/TrampolineBridge/ClosureTrampolineBridge/x64/ClosureTrampolineX64.cc
  source/dobby.cpp
  source/Backend/UserMode/PlatformUtil/Linux/ProcessRuntime.cc
  source/Backend/UserMode/UnifiedInterface/platform-posix.cc
  source/Backend/UserMode/ExecMemory/code-patch-tool-posix.cc
  source/Backend/UserMode/ExecMemory/clear-cache-tool-all.c
  external/logging/logging.cc
)
ASM=(
  source/TrampolineBridge/ClosureTrampolineBridge/arm64/closure_bridge_arm64.asm
  source/TrampolineBridge/ClosureTrampolineBridge/arm64/closure_trampoline_arm64.asm
)

OBJS=()
for f in "${SRCS[@]}"; do
  o="$OBJ/$(echo "$f" | tr '/' '_').o"
  case "$f" in
    *.c) $ZIG cc "${CFLAGS[@]}" -fno-stack-protector -c "$f" -o "$o" ;;
    *)   $ZIG c++ "${CFLAGS[@]}" "${CXXFLAGS[@]}" -c "$f" -o "$o" ;;
  esac
  OBJS+=("$o")
done
for f in "${ASM[@]}"; do
  o="$OBJ/$(echo "$f" | tr '/' '_').o"
  $ZIG cc "${CFLAGS[@]}" -fno-stack-protector -x assembler-with-cpp -c "$f" -o "$o"
  OBJS+=("$o")
done
$ZIG c++ "${CFLAGS[@]}" "${CXXFLAGS[@]}" -I"$NDK_SYSROOT/usr/include" -c "$SRC/rvset_native.cpp" -o "$OBJ/rvset_native.o"
OBJS+=("$OBJ/rvset_native.o")

$ZIG c++ -target aarch64-linux-android.24 -nostdlib -shared -o "$OUT/librvset_native.so" \
  "$LIB/24/crtbegin_so.o" \
  "${OBJS[@]}" \
  -Wl,--start-group \
  "$CLANG_RT" "$CLANG_UNWIND" "$LIB/libc++_static.a" "$LIB/libc++abi.a" \
  "$LIB/24/libc.so" "$LIB/24/libm.so" "$LIB/24/libdl.so" "$LIB/24/liblog.so" \
  -Wl,--end-group \
  "$LIB/24/crtend_so.o" \
  -Wl,-soname,librvset_native.so -Wl,-Bsymbolic \
  -Wl,--gc-sections -Wl,-z,max-page-size=16384

STRIP="${STRIP:-aarch64-linux-gnu-strip}"
if command -v "$STRIP" >/dev/null 2>&1; then
  "$STRIP" --strip-unneeded "$OUT/librvset_native.so"
fi
ls -la "$OUT/librvset_native.so"
