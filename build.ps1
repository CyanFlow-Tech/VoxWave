#requires -Version 7.4
param([switch]$RebuildEngine, [string]$KeyStore, [string]$KeyAlias, [switch]$CpuOnly)
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
if ($KeyStore) {
    $KeyStore=(Resolve-Path -LiteralPath $KeyStore).Path
    if (!$KeyAlias -or $KeyStore.StartsWith("$PSScriptRoot\", [StringComparison]::OrdinalIgnoreCase)) {
        throw '指定项目目录外的 -KeyStore 和相应的 -KeyAlias。'
    }
} elseif ($KeyAlias) { throw '缺少 -KeyStore' }
Push-Location $PSScriptRoot
try {
    $sdk=if ($env:ANDROID_HOME) {$env:ANDROID_HOME} else {"$env:LOCALAPPDATA\Android\Sdk"}
    $bt="$sdk/build-tools/33.0.2"
    $android="$sdk/platforms/android-33/android.jar"
    $cxx="$env:ANDROID_NDK_ROOT/toolchains/llvm/prebuilt/windows-x86_64/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so"
    foreach ($file in $android,$cxx,"$bt/aapt2.exe","$bt/zipalign.exe","$bt/lib/apksigner.jar") {
        if (!(Test-Path -LiteralPath $file -PathType Leaf)) {throw "找不到工具或依赖：$file"}
    }
    python -X utf8 -B prepare.py
    if ($RebuildEngine) { & ./engine/build.ps1 -CpuOnly:$CpuOnly }
    $native='reader_cpu','reader_fast'
    if (!$CpuOnly) { $native+='reader75','ggml','ggml-base','ggml-cpu','ggml-hexagon','ggml-htp-v75' }
    foreach ($name in $native) {
        if (!(Test-Path "engine/stage/lib$name.so")) {throw "缺少 lib$name.so，请加 -RebuildEngine 重建。只构建 ARM64 CPU 版可同时加 -CpuOnly。"}
    }
    $b="out/$([guid]::NewGuid().ToString('N'))"
    $lib="$b/lib/arm64-v8a"
    New-Item -ItemType Directory $lib,"$b/classes" | Out-Null
    & "$bt/aapt2.exe" compile --dir app/res -o "$b/res.zip"
    & "$bt/aapt2.exe" link -o "$b/base.apk" --manifest app/AndroidManifest.xml -I $android -A app/assets "$b/res.zip"
    javac --release 8 -encoding UTF-8 -cp "$android;.deps/classes.jar" -d "$b/classes" (Get-ChildItem app/*.java).FullName
    java -Xmx768m -cp .deps/r8.jar com.android.tools.r8.D8 --lib $android --min-api 28 --output $b .deps/classes.jar (Get-ChildItem "$b/classes" -Recurse -Filter *.class).FullName
    foreach ($name in $native) {Copy-Item "engine/stage/lib$name.so" $lib}
    Copy-Item $cxx,.deps/jni/arm64-v8a/libonnxruntime.so,.deps/jni/arm64-v8a/libonnxruntime4j_jni.so $lib
    jar uf "$b/base.apk" -C $b classes.dex -C $b lib notices/ggml.txt
    $apk="$b/voxwave-unsigned.apk"
    & "$bt/zipalign.exe" -f 4 "$b/base.apk" $apk
    & "$bt/zipalign.exe" -c 4 $apk
    if ($KeyStore) {
        java -jar "$bt/lib/apksigner.jar" sign --ks $KeyStore --ks-key-alias $KeyAlias --out "$b/voxwave.apk" $apk
        $apk="$b/voxwave.apk"
        java -jar "$bt/lib/apksigner.jar" verify $apk
    }
    Write-Host "输出：$((Resolve-Path $apk).Path)"
} finally {Pop-Location}
