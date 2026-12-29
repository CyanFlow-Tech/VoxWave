"""准备构建依赖。模型只在手机上下载，不参与 APK 构建。"""
import argparse
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import urllib.request
import zipfile

ROOT = Path(__file__).resolve().parent
WORK = ROOT / 'engine/work'
DEPS = ROOT / '.deps'
UPSTREAM = [
    ('app.tgz', 'qwen3-tts.cpp', '723f077f4b5162ffa278aecb6d2a4aeea67e93d4',
     'cd843ffd5f9f7e7bd0c9b3020a9089d6350f12ef4fec34de0ba4bbbcca7cbdc9', 'src'),
    ('gg.tgz', 'ggml', '717597a2aa208a78b773a146544f4d28825ff08b',
     '58b5ec0f9ecc53c48debc1209b6b24a3f65e4e672c5e8749b372c3e6972c5bef', 'src/ggml'),
]


def digest(file):
    h = hashlib.sha256()
    with file.open('rb') as f:
        for block in iter(lambda: f.read(1024 * 1024), b''):
            h.update(block)
    return h.hexdigest()


def get(name, url, expected):
    path = DEPS / name
    if not path.exists():
        print('下载', name, flush=True)
        with tempfile.TemporaryDirectory(dir=DEPS) as temp:
            part = Path(temp) / name
            with urllib.request.urlopen(url, timeout=90) as response, part.open('xb') as f:
                shutil.copyfileobj(response, f)
            if digest(part) != expected:
                raise ValueError(f'{name} SHA-256 不匹配')
            part.replace(path)
    elif digest(path) != expected:
        raise ValueError(f'缓存校验失败：{path}')
    return path


def sources():
    patch = ROOT / 'engine/streaming.patch'
    marker = WORK / 'source.lock'
    version = digest(patch) + ''.join(row[3] for row in UPSTREAM)
    if (WORK / 'src').exists():
        if not marker.is_file() or marker.read_text() != version:
            raise RuntimeError('源码或补丁版本已变化，请另用空的 engine/work 构建')
        return
    # 不在仓库根目录应用补丁，也不覆盖已有的本地源码。
    with tempfile.TemporaryDirectory(dir=WORK) as temp:
        for name, repo, rev, expected, subdir in UPSTREAM:
            archive = get(name, f'https://codeload.github.com/Markon101/{repo}/tar.gz/{rev}', expected)
            target = Path(temp) / subdir
            target.mkdir(exist_ok=True)
            subprocess.run(['tar', 'xzf', str(archive), '--strip-components', '1', '-C', str(target)], check=True)
        src = Path(temp) / 'src'
        subprocess.run(['git', '-c', 'core.autocrlf=false', 'apply', str(patch)], cwd=src,
                       env=dict(os.environ, GIT_CEILING_DIRECTORIES=str(Path(temp).resolve())), check=True)
        decoder = (src / 'src/audio_tokenizer_decoder.cpp').read_text(encoding='utf-8')
        if 'AudioTokenizerDecoder::decode_chunk' not in decoder:
            raise RuntimeError('有状态解码补丁未生效')
        src.rename(WORK / 'src')
        marker.write_text(version)


def android():
    get('r8.jar', 'https://dl.google.com/dl/android/maven2/com/android/tools/r8/8.7.18/r8-8.7.18.jar',
        '58366f77067207c39a17d469de7b05701d2877212a9c55201bcb0af43e59e903')
    ort = get('ort.aar', 'https://repo.maven.apache.org/maven2/com/microsoft/onnxruntime/onnxruntime-android/1.22.0/onnxruntime-android-1.22.0.aar',
              '04a4617a9c797cf49225595e45b5546081cb34c86ac817581141577d3b7dbfe2')
    with zipfile.ZipFile(ort) as archive:
        for name in ['classes.jar', 'jni/arm64-v8a/libonnxruntime.so', 'jni/arm64-v8a/libonnxruntime4j_jni.so']:
            archive.extract(name, DEPS)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('target', choices=['sources', 'android', 'all'], default='all', nargs='?')
    args = parser.parse_args()
    DEPS.mkdir(exist_ok=True)
    if args.target != 'android':
        WORK.mkdir(exist_ok=True)
        sources()
    if args.target != 'sources':
        android()
    print('依赖准备完毕')
