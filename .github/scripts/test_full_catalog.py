import importlib.util
import tempfile
import unittest
from pathlib import Path

spec = importlib.util.spec_from_file_location('full_catalog', Path(__file__).with_name('full-catalog.py'))
catalog = importlib.util.module_from_spec(spec)
spec.loader.exec_module(catalog)


class FullCatalogTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.source = self.root / 'source'
        self.own = self.root / 'own'
        self.own.mkdir()
        catalog.write(self.own / 'index.json', {
            'signingKey': catalog.CERT,
            'extensionList': {'extensions': [{'packageName': 'eu.kanade.tachiyomi.extension.zh.komiic'}]},
        })
        for module, body in [('zh/renamed', 'pkgName = "zh.komiic"'), ('en/example', '')]:
            path = self.source / 'src' / module / 'build.gradle.kts'
            path.parent.mkdir(parents=True)
            path.write_text(body, encoding='utf-8')
        self.plan = self.root / 'plan.json'
        catalog.plan(self.source, self.own, self.plan)
        self.output = self.root / 'out'
        self.shards = self.root / 'shards'

    def assemble(self):
        catalog.assemble(self.shards, self.plan, self.own, self.output, 'upstream', 'maintained')

    def test_verifier_accepts_each_output_format_and_rejects_other_signers(self):
        for prefix in ("Signer #1", "Signer:", "V1 Signer:", "V2 Signer:", "V3.0 Signer (SDK 28-32):"):
            with self.subTest(prefix=prefix):
                valid = f"{prefix} certificate SHA-256 digest: {catalog.CERT}\n"
                catalog.certificate(valid)
                with self.assertRaisesRegex(ValueError, "Hyperion certificate"):
                    catalog.certificate(valid + f"Signer #2 certificate SHA-256 digest: {'0' * 64}\n")
        with self.assertRaisesRegex(ValueError, "Hyperion certificate"):
            catalog.certificate(f"V2 Signer: public key SHA-256 digest: {catalog.CERT}\n")

    def test_plan_uses_the_same_case_sensitive_module_order_on_windows_and_linux(self):
        for name in ("zeta", "Zebra"):
            folder = self.source / "src" / "en" / name
            folder.mkdir()
            (folder / "build.gradle.kts").touch()
        catalog.plan(self.source, self.own, self.plan)
        self.assertEqual(catalog.read(self.plan)[0]["modules"], ["en/Zebra", "en/example", "en/zeta"])

    def test_missing_shard_does_not_publish(self):
        with self.assertRaisesRegex(ValueError, 'incomplete upstream build'):
            self.assemble()
        self.assertFalse(self.output.exists())

    def test_publish_checks_bytes_and_retains_ios_discovery(self):
        shard = self.shards / 'signed-1'
        shard.mkdir(parents=True)
        tag = 'full-example'
        release = f'https://github.com/{catalog.REPO}/releases/download/{tag}'
        for kind in ('apk', 'jar'):
            (shard / f'example.{kind}').write_bytes(kind.encode())
        catalog.write(shard / 'shard.json', {
            'tag': tag,
            'modules': ['en/example'],
            'extensions': [{'packageName': 'eu.kanade.tachiyomi.extension.en.example',
                            'resources': {'apkUrl': f'{release}/example.apk', 'jarUrl': f'{release}/example.jar'}}],
            'checksums': {file.name: catalog.sha256(file) for file in shard.iterdir()},
        })
        (shard / 'example.jar').write_bytes(b'corrupt')
        with self.assertRaisesRegex(ValueError, 'checksum mismatch'):
            self.assemble()
        self.assertFalse(self.output.exists())
        (shard / 'example.jar').write_bytes(b'jar')
        self.assemble()
        index = catalog.read(self.output / 'index.json')
        self.assertEqual(index['triomi']['indexUrl'], catalog.TRIOMI['indexUrl'])
        self.assertEqual(index['signingKey'], catalog.CERT)
        extensions = catalog.read(self.output / index['extensionListUrl'].rsplit('/', 1)[-1])['extensions']
        self.assertEqual([entry['packageName'].rsplit('.', 1)[-1] for entry in extensions], ['example', 'komiic'])


if __name__ == '__main__':
    unittest.main()
