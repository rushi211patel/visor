#!/bin/sh
# Builds liboremux.so: an FFmpeg that only reads and writes files, with remux.c, in one private library of its own. Run it only when
# remux.c or FFmpeg changes; the app is built with the libraries it leaves in app/src/main/jniLibs.
#
#   NDK=E:/.../android-ndk-r28c FFMPEG=E:/.../ffmpeg-8.1.4 WORK=E:/.../work sh native/remux/build.sh
#
# From Git Bash on Windows, with drive letters as above. The source is https://ffmpeg.org/releases/ffmpeg-8.1.4.tar.xz; check its
# signature. FFmpeg is under the LGPL 2.1 or later, built with nothing that changes that.
set -e
: "${NDK:?}" "${FFMPEG:?}" "${WORK:?}"
HERE=$(cd "$(dirname "$0")" && pwd -W)
ROOT=$(cd "$HERE/../.." && pwd -W)
BIN=$NDK/toolchains/llvm/prebuilt/windows-x86_64/bin
MAKE=$NDK/prebuilt/windows-x86_64/bin/make.exe
export TMPDIR="$WORK/tmp"
mkdir -p "$TMPDIR"

# The phones, and the virtual phone that tests a release.
for pair in arm64-v8a:aarch64 x86_64:x86_64; do
    abi=${pair%:*}
    arch=${pair#*:}
    cc="$BIN/clang.exe --target=$arch-linux-android29"
    mkdir -p "$WORK/$abi" "$ROOT/app/src/main/jniLibs/$abi"
    cd "$WORK/$abi"
    [ -f config.h ] || "$FFMPEG/configure" \
      --target-os=android --arch="$arch" --enable-cross-compile --cc="$cc" --ld="$cc" --host-cc="$cc" --host-ld="$cc" \
      --ar="$BIN/llvm-ar.exe" --ranlib="$BIN/llvm-ranlib.exe" --strip="$BIN/llvm-strip.exe" --nm="$BIN/llvm-nm.exe" \
      --enable-static --disable-shared --enable-pic --disable-asm --disable-debug --enable-small \
      --disable-programs --disable-doc --disable-autodetect --disable-everything \
      --disable-avdevice --disable-avfilter --disable-swscale --disable-swresample --disable-network \
      --enable-protocol=file \
      --enable-demuxer=mpegvideo,mov,mpegts,aac,mp3,ac3,eac3,flac,dts,m4v,matroska,ogg \
      --enable-muxer=mp4,matroska \
      --enable-parser=vp8,h264,hevc,aac,mpegaudio,ac3,dca,flac,vp9,av1,opus,vorbis,mpegvideo,mpeg4video \
      --enable-decoder=h264,hevc,vp8,vp9,mpeg2video,mpeg4,aac,mp3,mp2,ac3,eac3,dca,flac,alac,opus,vorbis \
      --enable-bsf=aac_adtstoasc,extract_extradata,h264_mp4toannexb,hevc_mp4toannexb,vp9_superframe
    # The make tool of the NDK does not know the /e/ way of naming a drive.
    sed -i -E 's#(^| |=)/([a-z])/#\1\U\2:/#g' Makefile ffbuild/config.mak
    "$MAKE" -j8
    out="$ROOT/app/src/main/jniLibs/$abi/liboremux.so"
    $cc -shared -fPIC -O2 -Wall -Werror -I. -I"$FFMPEG" "$HERE/remux.c" -Llibavformat -Llibavcodec -Llibavutil \
      -lavformat -lavcodec -lavutil -lm -lz -Wl,--exclude-libs,ALL -Wl,-Bsymbolic -Wl,-z,max-page-size=16384 -o "$out"
    "$BIN/llvm-strip.exe" "$out"
    ls -l "$out"
done
