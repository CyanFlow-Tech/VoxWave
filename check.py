"""校验语澜源码与可选的远端模型清单、构建产物。"""
import argparse
import json
from pathlib import Path
import re
import urllib.request
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parent
APP = ROOT / 'app'
ANDROID = '{http://schemas.android.com/apk/res/android}'


def require(condition, message):
    if not condition:
        raise SystemExit(message)


def source():
    manifest = ET.parse(APP / 'AndroidManifest.xml').getroot()
    require(manifest.get('package') == 'cn.voxwave.local', '应用 ID 不匹配')
    require(manifest.find('application').get(ANDROID + 'debuggable', 'false') == 'false', '调试开关已启用')
    require(manifest.find('instrumentation') is None, '测试入口不应随包发布')
    for subdir, expected in [('values', 'voxwave'), ('values-zh', '语澜')]:
        root = ET.parse(APP / 'res' / subdir / 'strings.xml')
        require(root.findtext("string[@name='app_name']") == expected, f'{subdir} 应用名不匹配')
    model = (APP / 'ModelFile.java').read_text(encoding='utf-8')
    files = re.findall(r'new ModelFile\("[^"]+","[^"]+","([^"]+)",(\d+)L,"([0-9a-f]{64})"\)', model)
    require(len(set(p for p, _, _ in files)) == 4, '模型清单不完整')
    print('应用 ID、名称、发布开关和本地模型清单通过')
    return model, files


def models(model, files):
    repo = re.search(r'https://modelscope\.cn/models/([\w.-]+/[\w.-]+)/resolve/master/', model)
    require(repo, '未找到 ModelScope 来源')
    url = f'https://modelscope.cn/api/v1/models/{repo[1]}/repo/files?Revision=master&Recursive=true'
    with urllib.request.urlopen(url, timeout=30) as response:
        entries = json.load(response)['Data']['Files']
    remote = {row['Path']: row for row in entries}
    for name, size, sha in files:
        item = remote.get(name, {})
        require(item.get('Size') == int(size) and item.get('Sha256') == sha, f'远端缺少或已替换：{name}')
        print('远端清单一致', name, size)


def package(path):
    libraries = {'reader_cpu', 'reader_fast', 'c++_shared', 'onnxruntime', 'onnxruntime4j_jni'}
    with zipfile.ZipFile(path) as apk:
        require(apk.testzip() is None, 'APK 数据损坏')
        names = set(apk.namelist())
        actual = {n for n in names if n.endswith('.so')}
        if 'lib/arm64-v8a/libreader75.so' in actual:
            libraries.update({'reader75', 'ggml', 'ggml-base', 'ggml-cpu', 'ggml-hexagon', 'ggml-htp-v75'})
        require(actual == {'lib/arm64-v8a/lib' + n + '.so' for n in libraries}, 'APK 原生库清单不匹配')
        require({'classes.dex', 'AndroidManifest.xml'} <= names, 'APK 缺少代码或清单')
        for asset in (APP / 'assets').rglob('*'):
            if asset.is_file():
                require(apk.read(asset.relative_to(APP).as_posix()) == asset.read_bytes(), f'资源不一致：{asset.name}')
        require(not any(n.lower().endswith(('.jks', '.pass', '.keystore', '.gguf', '.onnx', '.safetensors')) for n in names), '包内包含不应分发的文件')
    print(f'APK 资源和 {len(libraries)} 个 arm64 库通过')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--models', action='store_true', help='只请求公开文件元数据')
    parser.add_argument('--apk', type=Path)
    args = parser.parse_args()
    data = source()
    if args.models:
        models(*data)
    if args.apk:
        package(args.apk)
