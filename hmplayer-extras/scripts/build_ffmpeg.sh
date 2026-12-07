#!/bin/bash
# ব্যবহার: NDK=/path/to/ndk bash build_ffmpeg.sh <ffmpeg-src> <out-dir>
set -e
SRC="$1"; OUT="$2"
TC="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
mkdir -p "$OUT"; cd "$SRC"
./configure \
  --prefix="$OUT" --target-os=android --arch=aarch64 --enable-cross-compile \
  --cc="$TC/aarch64-linux-android24-clang" --nm="$TC/llvm-nm" --ar="$TC/llvm-ar" \
  --ranlib="$TC/llvm-ranlib" --strip="$TC/llvm-strip" \
  --disable-everything --disable-programs --disable-doc --disable-debug \
  --disable-avdevice --disable-avfilter --disable-swscale --disable-swresample \
  --disable-network --disable-shared --enable-static --enable-pic --enable-small \
  --extra-cflags="-fvisibility=hidden" \
  --enable-protocol=file \
  --enable-demuxer=asf,rm,mxf,ape,tta,wv \
  --enable-decoder=wmv1,wmv2,wmv3,vc1,rv10,rv20,rv30,rv40 \
  --enable-decoder=wmav1,wmav2,wmapro,wmalossless,ape,tta,wavpack,cook \
  --enable-decoder=ac3,eac3,dca,flac,alac,vorbis \
  --enable-decoder=pcm_s16le,pcm_s16be,pcm_s24le,pcm_s32le,pcm_u8,pcm_alaw,pcm_mulaw \
  --enable-parser=ac3,aac,mpegaudio,h264,mpeg4video,vc1
make -j"$(nproc)"
make install
rm -rf "$OUT/share" "$OUT/lib/pkgconfig"
