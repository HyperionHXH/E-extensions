import importlib.util
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

spec = importlib.util.spec_from_file_location('publisher', Path(__file__).with_name('publish-catalog-shard.py'))
publisher = importlib.util.module_from_spec(spec)
spec.loader.exec_module(publisher)


class ShardPublicationTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        root = Path(temp.name)
        self.source = root / 'source'
        self.source.mkdir()
        (self.source / 'LICENSE').write_bytes(b'license')
        self.shard = root / 'signed'
        self.shard.mkdir()
        for name in ('test.apk', 'test.jar'):
            (self.shard / name).write_bytes(name.encode())
        self.tag = 'fixture-release'
        download = f'https://github.com/{publisher.REPO}/releases/download/{self.tag}'
        self.manifest = {
            'tag': self.tag,
            'extensions': [{'resources': {'apkUrl': f'{download}/test.apk', 'jarUrl': f'{download}/test.jar'}}],
            'checksums': {path.name: publisher.catalog['sha256'](path) for path in self.shard.iterdir()},
        }
        publisher.catalog['write'](self.shard / 'shard.json', self.manifest)
        self.complete = {
            name: {'state': 'uploaded', 'digest': 'sha256:' + digest}
            for name, digest in {**self.manifest['checksums'],
                                 'LICENSE': publisher.catalog['sha256'](self.source / 'LICENSE')}.items()
        }

    def publish(self):
        publisher.publish(self.shard, self.source, 'fixture-upstream', 'fixture-target')

    def test_resumes_draft_without_reuploading_existing_assets(self):
        partial = {name: item for name, item in self.complete.items() if name != 'test.jar'}
        with patch.object(publisher, 'release', return_value={'id': 17, 'draft': True}), \
                patch.object(publisher, 'uploaded', side_effect=[partial, self.complete]), \
                patch.object(publisher, 'gh') as gh:
            self.publish()
        self.assertEqual(gh.call_args_list[0].args,
                         ('release', 'upload', self.tag, '-R', publisher.REPO, str(self.shard / 'test.jar')))
        self.assertEqual(gh.call_args_list[1].args, ('release', 'edit', self.tag, '-R', publisher.REPO,
                                                     '--draft=false', '--latest=false'))

    def test_refuses_to_overwrite_asset_with_different_digest(self):
        modified = {**self.complete, 'test.jar': {'state': 'uploaded', 'digest': 'sha256:' + '0' * 64}}
        with patch.object(publisher, 'release', return_value={'id': 17, 'draft': True}), \
                patch.object(publisher, 'uploaded', return_value=modified), \
                patch.object(publisher, 'gh') as gh:
            with self.assertRaisesRegex(ValueError, 'Refusing to overwrite'):
                self.publish()
        gh.assert_not_called()

    def test_new_release_uses_id_from_create_response(self):
        with patch.object(publisher, 'release', return_value=None) as lookup, \
                patch.object(publisher, 'uploaded', side_effect=[{}, self.complete]) as assets, \
                patch.object(publisher, 'gh', side_effect=['{"id":42,"draft":true}', '', '']) as gh:
            self.publish()
        lookup.assert_called_once_with(self.tag)
        self.assertEqual([call.args for call in assets.call_args_list], [(42,), (42,)])
        self.assertEqual(gh.call_args_list[-1].args[-2:], ('--draft=false', '--latest=false'))

    def test_already_published_shard_needs_no_writes(self):
        with patch.object(publisher, 'release', return_value={'id': 17, 'draft': False}), \
                patch.object(publisher, 'uploaded', return_value=self.complete), \
                patch.object(publisher, 'gh') as gh:
            self.publish()
        gh.assert_not_called()
