"""Verify embedded APK identity before any public release is created."""

import argparse
import json
import os
from pathlib import Path
import re
import shlex
import subprocess
import zipfile

ABIS = {'arm64-v8a', 'armeabi-v7a', 'x86_64'}
PACKAGE_SUFFIXES = {'foxfire': '.foxfire', 'trail': '.trail', 'hearth': ''}
BUILD_TOOLS = '36.0.0'


def verify_manifest(badging, plan):
    package = next((line for line in badging.splitlines() if line.startswith('package: ')), '')
    fields = dict(token.split('=', 1) for token in shlex.split(package.removeprefix('package: ')))
    expected = {
        'name': 'top.mcxiafeng.badger' + PACKAGE_SUFFIXES[plan['channel']],
        'versionName': plan['version_name'],
        'versionCode': str(plan['version_code']),
    }
    for key, value in expected.items():
        if fields.get(key) != value:
            raise ValueError(f'APK identity mismatch: {key}: {fields.get(key)!r} != {value!r}')
    if 'application-debuggable' in badging.splitlines():
        raise ValueError('Distributed APK must not be debuggable')


def normalize_certificate_sha256(value):
    if not isinstance(value, str):
        raise ValueError('必须提供预期签名证书的 SHA-256 指纹，不能从待验证 APK 自动推导')
    normalized = re.sub(r'[:\s]', '', value).lower()
    if not re.fullmatch(r'[0-9a-f]{64}', normalized):
        raise ValueError('签名证书 SHA-256 指纹必须为 64 位十六进制字符，可带冒号或空白')
    return normalized


def verify_signer(output, expected_cert_sha256):
    expected = normalize_certificate_sha256(expected_cert_sha256)
    counts = re.findall(r'^Number of signers:\s*(\d+)\s*$', output, re.MULTILINE)
    certificates = re.findall(
        r'^Signer #(\d+) certificate SHA-256 digest:[ \t]*(.*)$', output, re.MULTILINE)
    if counts != ['1'] or len(certificates) != 1 or certificates[0][0] != '1':
        raise ValueError('APK 必须恰好有一个签名者，并提供该签名者的证书 SHA-256 指纹')
    actual = normalize_certificate_sha256(certificates[0][1])
    if actual != expected:
        raise ValueError('APK 签名证书与预期 SHA-256 指纹不一致，请核对发布签名身份')


def verify_apk_signature(apk, signer, expected_cert_sha256):
    try:
        result = subprocess.run(
            ['java', '-jar', str(signer), 'verify', '--verbose', '--print-certs', str(apk)],
            check=True, capture_output=True, text=True, encoding='utf-8')
    except subprocess.CalledProcessError as exc:
        raise ValueError(f'APK 签名验证失败：{apk.name}（退出码 {exc.returncode}）') from exc
    try:
        verify_signer(result.stdout, expected_cert_sha256)
    except ValueError as exc:
        raise ValueError(f'{apk.name}: {exc}') from exc


def verify_apks(plan, apk_dir, sdk, expected_cert_sha256):
    expected_cert_sha256 = normalize_certificate_sha256(expected_cert_sha256)
    expected = {
        f"Badger-{plan['version_name']}-{plan['version_code']}-{plan['channel']}-{abi}.apk": abi
        for abi in ABIS
    }
    actual = {apk.name: apk for apk in apk_dir.glob('*.apk')}
    if set(actual) != set(expected):
        raise ValueError(f'Expected exactly three ABI APKs: {sorted(expected)}; got {sorted(actual)}')
    build_tools = sdk / f'build-tools/{BUILD_TOOLS}'
    analyzer = build_tools / ('aapt2.exe' if os.name == 'nt' else 'aapt2')
    signer = build_tools / 'lib/apksigner.jar'
    if not analyzer.is_file() or not signer.is_file():
        raise ValueError(
            f'Android SDK 缺少 Build Tools {BUILD_TOOLS}；请在 --sdk 或 ANDROID_HOME '
            f'指定的 SDK 中安装 build-tools;{BUILD_TOOLS}')
    for name, abi in expected.items():
        apk = actual[name]
        verify_apk_signature(apk, signer, expected_cert_sha256)
        badging = subprocess.check_output([str(analyzer), 'dump', 'badging', str(apk)],
                                          text=True, encoding='utf-8')
        verify_manifest(badging, plan)
        with zipfile.ZipFile(apk) as archive:
            native_abis = {item.split('/')[1] for item in archive.namelist()
                           if item.startswith('lib/') and item.endswith('.so')}
        if native_abis != {abi}:
            raise ValueError(f'Native ABI mismatch in {name}: {native_abis}')
        print(f'ReleaseApkVerifier: 签名身份、版本与 ABI 校验通过：{name}')


def resolve_sdk(supplied):
    if supplied is not None:
        return supplied
    configured = os.environ.get('ANDROID_HOME', '').strip()
    if not configured:
        raise ValueError(
            '未找到 Android SDK：请使用 --sdk 指定 SDK 根目录，或设置 ANDROID_HOME；'
            '本工具不读取 local.properties 的 sdk.dir')
    return Path(configured)


def main(argv=None):
    parser = argparse.ArgumentParser(description='公开发布前校验 APK 安装身份、ABI 和固定签名证书')
    parser.add_argument('--plan', type=Path, required=True)
    parser.add_argument('--apk-dir', type=Path, required=True)
    parser.add_argument('--expected-cert-sha256', required=True,
                        help='独立确认的发布证书 SHA-256 指纹，不能从待验证 APK 自动推导')
    parser.add_argument('--sdk', type=Path, help='Android SDK 根目录；默认使用 ANDROID_HOME')
    args = parser.parse_args(argv)
    try:
        expected = normalize_certificate_sha256(args.expected_cert_sha256)
        sdk = resolve_sdk(args.sdk)
        plan = json.loads(args.plan.read_text(encoding='utf-8'))
        verify_apks(plan, args.apk_dir, sdk, expected)
    except (ValueError, OSError, subprocess.CalledProcessError) as exc:
        parser.error(f'APK 校验失败：{exc}')


if __name__ == '__main__':
    main()
