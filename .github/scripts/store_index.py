"""Publish the Mihon protobuf view of an existing JSON extension store."""

# Vendored schema and bindings: keiyoushi/extensions-source@d39460e4fa78c36ea33b51eead0e2a8539167833.
# See index-protocol.LICENSE.

import argparse
import json
from pathlib import Path

from google.protobuf.json_format import ParseDict

import index_pb2


def write_index(directory: Path, metadata_url: str | None = None) -> None:
    store = json.loads((directory / "index.json").read_bytes())
    # Triomi discovers JavaScript rules via JSON; Mihon's schema has no such field.
    triomi = store.pop("triomi", None)
    if "extensionListUrl" in store:
        # ShinKu expects a protobuf list behind a protobuf header. Inline the
        # existing JSON list so both formats keep their original entry points.
        list_name = store.pop("extensionListUrl").rsplit("/", 1)[-1]
        store["extensionList"] = json.loads((directory / list_name).read_bytes())
    index = ParseDict(store, index_pb2.Index())
    (directory / "index.pb").write_bytes(index.SerializeToString(deterministic=True))
    if metadata_url is not None:
        metadata = {
            "index_v2": metadata_url,
            "meta": {
                "name": store["name"],
                "shortName": store["badgeLabel"],
                "website": store["contact"]["website"],
                "signingKeyFingerprint": store["signingKey"],
            },
        }
        if triomi is not None:
            metadata["triomi"] = triomi
        (directory / "repo.json").write_text(json.dumps(metadata, indent=2) + "\n", encoding="utf-8")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", nargs="+", type=Path)
    parser.add_argument("--metadata-url", help="Also publish repo.json with this modern index URL")
    args = parser.parse_args()
    if args.metadata_url and len(args.directory) != 1:
        parser.error("--metadata-url requires one directory")
    for directory in args.directory:
        write_index(directory, args.metadata_url)


if __name__ == "__main__":
    main()
