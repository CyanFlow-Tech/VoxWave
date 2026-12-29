#requires -Version 7.4
param([switch]$CpuOnly, [switch]$NoLlamafile)
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
Push-Location $PSScriptRoot
try {
if (!$env:ANDROID_NDK_ROOT) { throw '请设置 ANDROID_NDK_ROOT（NDK r30）' }
$ndk=(Resolve-Path $env:ANDROID_NDK_ROOT).Path.Replace('\','/')
$llvm="$ndk/toolchains/llvm/prebuilt/windows-x86_64"
$ninja=if($env:NINJA){(Resolve-Path $env:NINJA).Path.Replace('\','/')}else{(Get-Command ninja.exe).Source.Replace('\','/')}
if (!(Test-Path work/source.lock)) {throw '请先在项目根目录执行 python prepare.py sources'}
$dir=(Resolve-Path work).Path.Replace('\','/')
if (!$CpuOnly) {
    foreach ($f in 'dsp/libggml-htp-v75.so','dsp/htp_iface.h','dsp/htp_iface_stub.c','6.4.0.2/incs/rpcmem.h') {
        if(!(Test-Path -LiteralPath "work/$f")){throw "缺少 $f，请准备 Linux 生成的 host.tgz，或使用 -CpuOnly"}
    }
}
New-Item -Type Directory -Force stage | Out-Null
$src="$dir/src/src"
[IO.File]::WriteAllText("$dir/tts_transformer.h",[IO.File]::ReadAllText("$src/tts_transformer.h").Replace('private:', 'public:'))
Copy-Item "$src/tts_transformer.cpp" work/
$common=@('-G','Ninja',"-DCMAKE_MAKE_PROGRAM=$ninja","-DCMAKE_TOOLCHAIN_FILE=$ndk/build/cmake/android.toolchain.cmake",
    '-DANDROID_ABI=arm64-v8a','-DCMAKE_BUILD_TYPE=Release','-DGGML_NATIVE=OFF','-DGGML_OPENMP=OFF',
    '-DGGML_BUILD_TESTS=OFF','-DGGML_BUILD_EXAMPLES=OFF','-DGGML_CCACHE=OFF','-DGGML_CPU_KLEIDIAI=OFF')

function Build-Worker($name, $api, $arch, $objDir, $libs, $defines) {
    $opt=@("--target=aarch64-linux-android$api",'-std=c++17',$arch,'-O3','-DQWEN3_TTS_TIMING',
           '-Iwork','-Iwork/src/ggml/include','-Iwork/src/src','-fPIC') + $defines
    $obj=@()
    foreach($unit in 'gguf_loader','text_tokenizer','coreml_code_predictor_stub','audio_tokenizer_decoder'){
        $obj+="$objDir/$unit.o"
        & "$llvm/bin/clang++.exe" @opt -c "$src/$unit.cpp" -o "$objDir/$unit.o"
    }
    & "$llvm/bin/clang++.exe" @opt worker.cpp @obj @libs -llog -o "work/$name"
    & "$llvm/bin/llvm-strip.exe" --strip-unneeded -o "stage/lib$name.so" "work/$name"
}

if (!$CpuOnly) {
    New-Item -Type Directory -Force work/6.4.0.2/build/cmake | Out-Null
    Copy-Item hexagon_fun.cmake work/6.4.0.2/build/cmake/
    $arch='-march=armv8.6-a+dotprod+i8mm'
    cmake -S work/src/ggml -B work/gb @common -DANDROID_PLATFORM=android-30 -DANDROID_STL=c++_shared `
        "-DCMAKE_C_FLAGS=$arch" "-DCMAKE_CXX_FLAGS=$arch" -DGGML_HEXAGON=ON -DGGML_HEXAGON_ARCHITECTURES:STRING= `
        "-DHEXAGON_SDK_ROOT=$dir/6.4.0.2" "-DHEXAGON_TOOLS_ROOT=$dir/dsp" -DBUILD_SHARED_LIBS=ON -DGGML_HEXAGON_USE_SPHAL=OFF *> work/config.log
    cmake --build work/gb --target ggml -j 6 *> work/host.log
    Copy-Item work/dsp/libggml-htp-v75.so stage/
    Get-ChildItem work/gb -Recurse -File -Filter 'libggml*.so' | ForEach-Object {& "$llvm/bin/llvm-strip.exe" --strip-unneeded -o "stage/$($_.Name)" $_.FullName}
    Build-Worker reader75 30 $arch work @('-Lstage','-lggml','-lggml-cpu','-lggml-base','-lggml-hexagon') @()
}

# 各自独立的 CMake 缓存、目标文件和静态库；绝不从 stage 链接 V75 的共享库。
foreach ($variant in 'cpu','fast') {
    $build="work/gb-$variant"
    $arch=if ($variant -eq 'cpu') {'-march=armv8-a'} else {'-march=armv8-a+fp16+dotprod'}
    $llamafile=if ($variant -eq 'fast' -and !$NoLlamafile) {'ON'} else {'OFF'}
    cmake -S work/src/ggml -B $build @common -DANDROID_PLATFORM=android-28 -DANDROID_STL=c++_static `
        "-DCMAKE_C_FLAGS=$arch" "-DCMAKE_CXX_FLAGS=$arch" "-DCMAKE_ARCHIVE_OUTPUT_DIRECTORY=$dir/gb-$variant/lib" `
        -DBUILD_SHARED_LIBS=OFF -DGGML_BACKEND_DL=OFF -DGGML_HEXAGON=OFF "-DGGML_LLAMAFILE=$llamafile" *> "work/config-$variant.log"
    cmake --build $build --target ggml -j 6 *> "work/host-$variant.log"
    $libs=@('-static-libstdc++',"$build/lib/libggml.a","$build/lib/libggml-cpu.a","$build/lib/libggml-base.a",'-ldl')
    $defines=@('-DRB_CPU_ONLY')
    if ($llamafile -eq 'ON') { $defines+='-DRB_LLAMAFILE' }
    Build-Worker "reader_$variant" 28 $arch $build $libs $defines
}
Get-ChildItem stage | Select-Object Name,Length
} finally {Pop-Location}
