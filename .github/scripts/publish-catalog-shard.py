#!/usr/bin/env python3
"""Publish a verified shard, resuming an interrupted draft without replacing assets."""

import argparse
import json
import runpy
import subprocess
import time
from pathlib import Path

catalog = runpy.run_path(str(Path(__file__).with_name('full-catalog.py')))
REPO = catalog['REPO']


def gh(*args):
    return subprocess.check_output(['gh', *args], text=True, encoding='utf-8')


def release(tag):
    pages = json.loads(gh('api', '--paginate', '--slurp', f'repos/{REPO}/releases?per_page=100'))
    return next((row for page in pages for row in page if row['tag_name'] == tag), None)


def uploaded(release_id):
    pages = json.loads(gh('api', '--paginate', '--slurp', f'repos/{REPO}/releases/{release_id}/assets?per_page=100'))
    return {item['name']: item for page in pages for item in page}


def publish(directory, source, upstream_revision, target):
    manifest = catalog['verify_shard'](directory)
    tag = manifest['tag']
    files = {name: directory / name for name in manifest['checksums']}
    for name in ('LICENSE', 'NOTICE'):
        path = source / name
        if path.is_file() or name == 'LICENSE':
            files[name] = path
    expected = {'LICENSE': catalog['sha256'](files['LICENSE']), **manifest['checksums']}
    if 'NOTICE' in files:
        expected['NOTICE'] = catalog['sha256'](files['NOTICE'])
    current = release(tag)
    if current is None:
        current = json.loads(gh(
            'api', '--method', 'POST', f'repos/{REPO}/releases',
            '-f', f'tag_name={tag}', '-f', f'target_commitish={target}',
            '-f', f'name=Hyperion Extensions · {tag}', '-F', 'draft=true', '-f', 'make_latest=false',
            '-f', f'body=Built from [Keiyoushi source](https://github.com/keiyoushi/extensions-source/tree/{upstream_revision}) '
                  'and signed by Hyperion. Not an official Keiyoushi release.',
        ))
    release_id = current['id']
    existing = uploaded(release_id)
    missing = []
    for name, digest in expected.items():
        item = existing.get(name)
        if item is None:
            missing.append(str(files[name]))
        elif item['state'] != 'uploaded' and current['draft']:
            gh('api', '--method', 'DELETE', f"repos/{REPO}/releases/assets/{item['id']}")
            missing.append(str(files[name]))
        elif item['state'] != 'uploaded' or item['digest'] != f'sha256:{digest}':
            raise ValueError(f'Refusing to overwrite a mismatched release asset: {name}')
    if missing and not current['draft']:
        raise ValueError(f'Published release assets missing for {tag}')
    if missing:
        # Keep draft progress when GitHub throttles writes. Small spaced batches
        # stay below the secondary content-creation limits in a single job.
        for start in range(0, len(missing), 16):
            if start:
                time.sleep(8)
            gh('release', 'upload', tag, '-R', REPO, *missing[start:start + 16])
        existing = uploaded(release_id)
    if any(name not in existing or existing[name]['state'] != 'uploaded'
           or existing[name]['digest'] != f'sha256:{digest}' for name, digest in expected.items()):
        raise ValueError(f'Incomplete or mismatched release assets for {tag}')
    if current['draft']:
        gh('release', 'edit', tag, '-R', REPO, '--draft=false', '--latest=false')
    print(f'Published and verified {tag}: {len(expected)} assets', flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('directory', type=Path)
    parser.add_argument('source', type=Path)
    parser.add_argument('upstream_revision')
    parser.add_argument('target')
    publish(**vars(parser.parse_args()))


if __name__ == '__main__':
    main()
