#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")/work"
test -f 6.4.0.2/build/cmake/hexagon_fun.cmake || { echo '请先将 Linux Hexagon SDK 解压到 engine/work/6.4.0.2' >&2; exit 1; }
export TMPDIR=$PWD HEXAGON_SDK_ROOT=$PWD/6.4.0.2
export HEXAGON_TOOLS_ROOT=$HEXAGON_SDK_ROOT/tools/HEXAGON_Tools/19.0.04 DEFAULT_DSP_ARCH=v75 DEFAULT_TOOLS_VARIANT=toolv19 DEFAULT_NO_QURT_INC=0 DEFAULT_HLOS_ARCH=64
export DEFAULT_HEXAGON_TOOLS_ROOT=$HEXAGON_TOOLS_ROOT PATH=$HEXAGON_TOOLS_ROOT/Tools/bin:$HEXAGON_SDK_ROOT/ipc/fastrpc/qaic/bin:$PATH
export QAIC_EXE=$HEXAGON_SDK_ROOT/ipc/fastrpc/qaic/bin/qaic
src=$PWD/src/ggml/src/ggml-hexagon/htp
cmake -S "$src" -B dsp -DCMAKE_BUILD_TYPE=Release "-DCMAKE_TOOLCHAIN_FILE=$src/cmake-toolchain.cmake" "-DHEXAGON_SDK_ROOT=$HEXAGON_SDK_ROOT" "-DHEXAGON_TOOLS_ROOT=$HEXAGON_TOOLS_ROOT" -DGGML_HEXAGON_FP32_QUANTIZE_GROUP_SIZE=128 -DDSP_VERSION=v75 -DPREBUILT_LIB_DIR=toolv19_v75 "-DGGML_HEXAGON_QAIC_DIR=$HEXAGON_SDK_ROOT/ipc/fastrpc/qaic"
cmake --build dsp -j3
cp 6.4.0.2/ipc/fastrpc/rpcmem/inc/rpcmem.h 6.4.0.2/incs/
tar czf host.tgz dsp/htp_iface.h dsp/htp_iface_stub.c dsp/libggml-htp-v75.so 6.4.0.2/incs
