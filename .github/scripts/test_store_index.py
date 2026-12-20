import json
import tempfile
import unittest
from pathlib import Path

import index_pb2
from store_index import write_index


class StoreIndexTest(unittest.TestCase):
    def test_split_store_resolves_to_inline_entries_with_original_download_urls(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            apk = "https://example.org/releases/v2/plugin.apk"
            entry = {
                "name": "插件", "packageName": "example.extension", "versionCode": "2",
                "versionName": "1.6.2", "extensionLib": "1.6", "contentWarning": "CONTENT_WARNING_MIXED",
                "resources": {"apkUrl": apk, "iconUrl": "https://example.org/icon.png"},
                "sources": [{"id": "9223372036854775807", "name": "例", "language": "zh"}],
            }
            catalog = {"indexUrl": "https://example.org/triomi/index.json"}
            modern = {
                "name": "Example", "badgeLabel": "EX", "signingKey": "a" * 64,
                "contact": {"website": "https://example.org", "discord": None},
                "extensionListUrl": "https://example.org/branch/extensions.json", "triomi": catalog,
            }
            (root / "index.json").write_text(json.dumps(modern), encoding="utf-8")
            (root / "extensions.json").write_text(json.dumps({"extensions": [entry]}), encoding="utf-8")
            url = "https://example.org/branch/index.json"
            write_index(root, url)

            decoded = index_pb2.Index.FromString((root / "index.pb").read_bytes())
            (plugin,) = decoded.extensionList.extensions
            self.assertEqual((plugin.resources.apkUrl, plugin.sources[0].id, plugin.contentWarning),
                             (apk, 2**63 - 1, index_pb2.CONTENT_WARNING_MIXED))
            metadata = json.loads((root / "repo.json").read_bytes())
            self.assertEqual((metadata["index_v2"], metadata["triomi"], metadata["meta"]["signingKeyFingerprint"]),
                             (url, catalog, decoded.signingKey))
            self.assertEqual(json.loads((root / "index.json").read_bytes()), modern)


if __name__ == "__main__":
    unittest.main()
