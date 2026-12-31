#!/usr/bin/env python3
"""Read-only checks for a built QuillLeaf APK.

This script embeds no local paths, signer fingerprint, package, or version.
Expectations are supplied by the caller. It requires Python 3 and Android
build-tools; Pillow is needed only for the optional personal-icon check.
The strict icon-layout checks target unoptimized debug resources; pass
--allow-optimized-resources for a release APK with shortened resource names.
"""

from __future__ import annotations

import argparse
import hashlib
import io
import os
import re
import shutil
import subprocess
import sys
import zipfile
from pathlib import Path


PRIVATE_MARKER = 'featherbook_private_art'
ICON_ENTRIES = (
    'res/mipmap-anydpi-v26/ic_launcher.xml',
    'res/mipmap-anydpi-v26/ic_launcher_round.xml',
    'res/mipmap-mdpi-v4/ic_launcher.xml',
    'res/mipmap-mdpi-v4/ic_launcher_round.xml',
    'res/drawable/ic_launcher_foreground.xml',
)


def require(condition, message):
    if not condition:
        raise SystemExit(message)


def build_tool(name):
    sdk = os.environ.get('ANDROID_HOME') or os.environ.get('ANDROID_SDK_ROOT')
    candidates = []
    if sdk:
        tools = Path(sdk) / 'build-tools'
        if tools.is_dir():
            versions = sorted(
                (p for p in tools.iterdir() if p.is_dir()),
                key=lambda p: [int(x) for x in re.findall(r'\d+', p.name)],
            )
            candidates += [p / name for p in reversed(versions)]
    found = shutil.which(name)
    if found:
        candidates.append(Path(found))
    for candidate in candidates:
        for suffix in ('', '.exe', '.bat', '.cmd'):
            path = Path(str(candidate) + suffix)
            if path.is_file():
                return path
    raise SystemExit(f'Cannot find {name}; set ANDROID_HOME or ANDROID_SDK_ROOT.')


def run(*args):
    args = [str(x) for x in args]
    if Path(args[0]).suffix.lower() in ('.bat', '.cmd'):
        args = ['cmd', '/c', *args]
    completed = subprocess.run(
        args,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
        encoding='utf8',
        errors='replace',
    )
    if completed.returncode:
        raise SystemExit(completed.stdout)
    return completed.stdout


def xmltree(aapt2, apk, entry):
    return run(aapt2, 'dump', 'xmltree', '--file', entry, apk)


def archive_contains(archive, needle):
    for name in archive.namelist():
        if needle in archive.read(name):
            return True
    return False


def parse_args():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--mode', choices=('art-free', 'personal'), required=True)
    parser.add_argument('--expect-package', required=True)
    parser.add_argument('--expect-version-code', required=True)
    parser.add_argument('--expect-version-name', required=True)
    parser.add_argument('--expect-label', default='QuillLeaf')
    parser.add_argument('--expect-label-zh-cn', default='QuillLeaf')
    parser.add_argument('--expect-min-sdk', type=int)
    parser.add_argument('--expect-target-sdk', type=int)
    parser.add_argument('--expect-sha256')
    parser.add_argument('--skip-signing', action='store_true')
    parser.add_argument('--expect-debug-signer', action='store_true')
    parser.add_argument('--expect-cert-sha256')
    parser.add_argument('--private-source', type=Path)
    parser.add_argument('--expect-private-px', type=int)
    parser.add_argument('--allow-optimized-resources', action='store_true',
                        help='release-style APK with shortened resource entry names')
    parser.add_argument('--forbid-label', action='append', default=[],
                        help='legacy launcher label that must be absent from badging')
    parser.add_argument('--forbid-resource-text', action='append', default=[],
                        help='legacy text that must be absent from compiled resources')
    return parser.parse_args()


def main():
    if hasattr(sys.stdout, 'reconfigure'):
        sys.stdout.reconfigure(encoding='utf8')
    args = parse_args()
    apk = args.apk.resolve()
    require(apk.is_file(), 'APK not found')
    if args.mode == 'personal':
        require(args.private_source is not None and args.private_source.is_file(),
                '--private-source is required for --mode personal')
        require(not args.allow_optimized_resources,
                '--allow-optimized-resources is only valid for public art-free checks')
    if args.skip_signing:
        require(not args.expect_debug_signer and not args.expect_cert_sha256,
                '--skip-signing cannot be combined with signer expectations')

    apk_sha = hashlib.sha256(apk.read_bytes()).hexdigest()
    if args.expect_sha256:
        require(apk_sha == args.expect_sha256.lower().replace(':', ''),
                'APK SHA-256 mismatch')

    aapt2 = build_tool('aapt2')
    badging = run(aapt2, 'dump', 'badging', apk)
    match = re.search(
        r"^package: name='([^']+)' versionCode='([^']+)' versionName='([^']+)'",
        badging,
        re.M,
    )
    expected = (args.expect_package, args.expect_version_code, args.expect_version_name)
    require(match is not None and match.groups() == expected,
            'package or version mismatch')
    require(f"application-label:'{args.expect_label}'" in badging,
            'default application label mismatch')
    require(f"application-label-zh-CN:'{args.expect_label_zh_cn}'" in badging,
            'zh-CN application label mismatch')
    for label in args.forbid_label:
        require(f"application-label:'{label}'" not in badging
                and f"application-label-zh-CN:'{label}'" not in badging,
                'forbidden legacy launcher label is present')
    if args.allow_optimized_resources:
        require(f"application: label='{args.expect_label}' icon='" in badging,
                'application label or launcher icon mismatch')
    else:
        require(
            f"application: label='{args.expect_label}' icon='res/mipmap-anydpi-v26/ic_launcher.xml'"
            in badging,
            'application label or launcher icon mismatch',
        )
    if args.expect_min_sdk is not None:
        require(f"minSdkVersion:'{args.expect_min_sdk}'" in badging, 'minSdk mismatch')
    if args.expect_target_sdk is not None:
        require(f"targetSdkVersion:'{args.expect_target_sdk}'" in badging, 'targetSdk mismatch')

    if not args.skip_signing:
        apksigner = build_tool('apksigner')
        signing = run(apksigner, 'verify', '--verbose', '--print-certs', apk)
        require('Verified using v2 scheme (APK Signature Scheme v2): true' in signing,
                'APK Signature Scheme v2 verification failed')
        if args.expect_debug_signer:
            require('Signer #1 certificate DN: C=US, O=Android, CN=Android Debug' in signing,
                    'APK is not signed by the standard Android debug certificate')
        if args.expect_cert_sha256:
            cert = re.search(
                r'Signer #1 certificate SHA-256 digest:\s*([0-9a-fA-F:]+)', signing
            )
            require(
                cert is not None
                and cert.group(1).replace(':', '').lower() == args.expect_cert_sha256.lower().replace(':', ''),
                'signer certificate SHA-256 mismatch',
            )

    resources = run(aapt2, 'dump', 'resources', apk)
    require('mipmap/ic_launcher' in resources and 'mipmap/ic_launcher_round' in resources,
            'launcher icon resources are missing')
    for text in args.forbid_resource_text:
        require(text not in resources,
                'forbidden legacy text is present in compiled resources')
    with zipfile.ZipFile(apk) as archive:
        names = archive.namelist()
        foreground = None
        if not args.allow_optimized_resources:
            for entry in ICON_ENTRIES:
                require(entry in names, f'missing APK entry: {entry}')
            round_icon = xmltree(aapt2, apk, 'res/mipmap-anydpi-v26/ic_launcher_round.xml')
            require('E: adaptive-icon' in round_icon and 'E: foreground' in round_icon,
                    'adaptive round icon is incomplete')
            legacy_icon = xmltree(aapt2, apk, 'res/mipmap-mdpi-v4/ic_launcher.xml')
            legacy_round = xmltree(aapt2, apk, 'res/mipmap-mdpi-v4/ic_launcher_round.xml')
            require('E: layer-list' in legacy_icon and ':shape(0x0101019a)=0' in legacy_icon,
                    'legacy square launcher icon is incomplete')
            require('E: layer-list' in legacy_round and ':shape(0x0101019a)=1' in legacy_round,
                    'legacy round launcher icon is incomplete')
            foreground = xmltree(aapt2, apk, 'res/drawable/ic_launcher_foreground.xml')

        if args.mode == 'art-free':
            require(PRIVATE_MARKER not in resources,
                    'private icon resource unexpectedly present in APK')
            require(not [name for name in names if PRIVATE_MARKER in name],
                    'private icon entry unexpectedly present in APK')
            require(not archive_contains(archive, PRIVATE_MARKER.encode('utf-8')),
                    'private icon marker unexpectedly present in APK data')
            if args.allow_optimized_resources:
                detail = 'optimized resource names (launcher resources present; private marker absent)'
            else:
                require('#ff315f50' in resources, 'unexpected public launcher background')
                require('E: vector' in foreground and 'E: path' in foreground,
                        'public foreground is not the expected vector icon')
                require('#ffad6549' in foreground and '#fffffdf1' in foreground,
                        'public vector colours differ from the default design')
                detail = 'original vector foreground and public launcher layout; no private resource'
        else:
            from PIL import Image

            source = args.private_source.resolve()
            source_bytes = source.read_bytes()
            source_sha = hashlib.sha256(source_bytes).hexdigest()
            matches = [
                name for name in names
                if hashlib.sha256(archive.read(name)).hexdigest() == source_sha
            ]
            require(any(PRIVATE_MARKER in name for name in matches),
                    'APK does not contain the supplied private PNG')
            packed_bytes = archive.read(matches[0])
            packed = Image.open(io.BytesIO(packed_bytes))
            source_image = Image.open(io.BytesIO(source_bytes))
            require(packed.size == source_image.size and packed.width == packed.height,
                    'packed PNG and source PNG dimensions differ or are not square')
            if args.expect_private_px is not None:
                require(packed.size == (args.expect_private_px, args.expect_private_px),
                        'private PNG does not match the expected pixel size')
            require('drawable/featherbook_private_art' in resources,
                    'private launcher drawable is missing')
            require('E: layer-list' in foreground and '72.000000dp' in foreground,
                    'private adaptive foreground layout is unexpected')
            for text in (source.name, str(source), str(source.parent)):
                require(not archive_contains(archive, text.encode('utf8')),
                        'private source path or filename metadata leaked into APK')
            detail = 'supplied square PNG is packaged byte-for-byte at the expected debug drawable; no source metadata in APK'

    print('PASS:', args.mode, apk.name)
    print('  package/version:', args.expect_package, args.expect_version_code, args.expect_version_name)
    print('  labels: default ' + args.expect_label + ', zh-CN ' + args.expect_label_zh_cn)
    print('  signing:', 'checks skipped' if args.skip_signing else 'APK Signature Scheme v2 verified')
    print('  icon:', detail)
    print('  apk size/sha256:', apk.stat().st_size, apk_sha)
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
