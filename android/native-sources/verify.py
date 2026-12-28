"""Check the recorded APK entries and optionally an offline source directory."""

import argparse
import csv
import hashlib
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent


def digest(stream):
    sha = hashlib.sha256()
    for block in iter(lambda: stream.read(1024 * 1024), b""):
        sha.update(block)
    return sha.hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--sources", type=Path, help="Directory containing source archives")
    args = parser.parse_args()
    failures = 0
    entries = (HERE / "apk.sha256").read_text(encoding="utf-8").splitlines()
    with zipfile.ZipFile(args.apk) as apk:
        names = apk.namelist()
        for line in entries:
            expected, name = line.split("  ", 1)
            if names.count(name) == 1:
                with apk.open(name) as stream:
                    if digest(stream) == expected:
                        continue
            print("Missing, duplicate or changed APK entry:", name)
            failures += 1
    print(f"APK entries matched: {len(entries) - failures}/{len(entries)}")
    if args.sources is not None:
        if not args.sources.is_dir():
            parser.error("--sources must be a directory")
        hashes = set()
        for path in args.sources.iterdir():
            if path.is_file() and not path.is_symlink():
                with path.open("rb") as stream:
                    hashes.add(digest(stream))
        with (HERE / "archives.tsv").open(encoding="utf-8", newline="") as stream:
            rows = list(csv.DictReader(stream, delimiter="\t"))
        missing = [r for r in rows if r["sha256"] not in hashes]
        for row in missing:
            print("Missing or changed archive:", row["component"], row["url"])
        print(f"Archive hashes matched: {len(rows) - len(missing)}/{len(rows)}")
        failures += len(missing)
    return int(bool(failures))


if __name__ == "__main__":
    raise SystemExit(main())
