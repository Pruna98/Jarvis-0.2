#!/usr/bin/env bash
# Сборка libllama-android.so (один файл: llama.cpp b6099 + ggml CPU + JNI) под arm64-v8a.
# На телефоне: host clang пакета AndroidHarness таргетится в Android bionic,
# поэтому NDK не нужен. На обычном Linux/CI нужен NDK clang с --target.
# Вход: $LLAMA_DIR — распаковка llama.cpp b6099. Выход: $OUT/libllama-android.so
set -euo pipefail
LLAMA_DIR="${LLAMA_DIR:?задайте LLAMA_DIR}"
OUT="${OUT:?задайте OUT}"
CXX="${CXX:-clang++}"
mkdir -p "$OUT/obj"
cd "$LLAMA_DIR"
SRCS=()
for f in src/*.cpp ggml/src/ggml.c ggml/src/ggml.cpp ggml/src/ggml-alloc.c \
         ggml/src/ggml-backend.cpp ggml/src/ggml-backend-reg.cpp ggml/src/ggml-opt.cpp \
         ggml/src/ggml-quants.c ggml/src/ggml-threading.cpp ggml/src/gguf.cpp \
         ggml/src/ggml-cpu/*.cpp ggml/src/ggml-cpu/*.c \
         ggml/src/ggml-cpu/arch/arm/*.cpp ggml/src/ggml-cpu/arch/arm/*.c \
         ggml/src/ggml-cpu/llamafile/sgemm.cpp; do
  SRCS+=("$f")
done
SRCS+=("$OUT/llama_jni.cpp")
CLANG_INC="$(dirname "$(dirname "$(find "$PREFIX/lib/clang" -name stdbool.h | head -1)")")"
INC=(-Iinclude -Iggml/include -Iggml/src -Isrc -Iggml/src/ggml-cpu -I"$PREFIX/include/c++/v1" -I"$CLANG_INC/include" -I"$PREFIX/include" -I"$PREFIX/include/aarch64-linux-android")
DEFS=(-DGGML_USE_CPU -DGGML_BACKEND_DL=0 -DLLAMA_BACKEND_SHARED=0 -DGGML_SCHED_MAX_BACKENDS=1 '-DGGML_VERSION="b6099"' '-DGGML_COMMIT="b6099"' '-DLLAMA_BUILD_COMMIT="b6099"' '-DLLAMA_BUILD_NUMBER=6099')
TARGET=(-target aarch64-linux-android26 -march=armv8.2-a+dotprod)
CXXFLAGS=(-O2 -fPIC -std=c++17 -Wno-everything)
CFLAGS=(-O2 -fPIC -std=c11 -Wno-everything)
OBJS=()
i=0
for f in "${SRCS[@]}"; do
  obj="$OUT/obj/obj$i.o"; i=$((i+1))
  if [ -s "$obj" ] && [ "$obj" -nt "$f" ]; then echo "CACHED $f"; OBJS+=("$obj"); continue; fi
  case "$f" in
    *.c) clang "${TARGET[@]}" "${CFLAGS[@]}" "${INC[@]}" "${DEFS[@]}" -c "$f" -o "$obj" ;;
    *)   $CXX "${TARGET[@]}" "${CXXFLAGS[@]}" "${INC[@]}" "${DEFS[@]}" -c "$f" -o "$obj" ;;
  esac
  OBJS+=("$obj")
  echo "OK $f"
done
$CXX "${TARGET[@]}" -fPIC -shared "-B$PREFIX/lib" "-L$PREFIX/lib" "-resource-dir=$PREFIX/lib/clang/21" -o "$OUT/libllama-android.so" "${OBJS[@]}" "$PREFIX/lib/libc++_shared.so" -llog -ldl -lm
cp "$PREFIX/lib/libc++_shared.so" "$OUT/libc++_shared.so"
echo "BUILT $OUT/libllama-android.so"
