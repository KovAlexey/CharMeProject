"""Wrap a developer JSON preset in an importable .charlist package."""
import argparse
import json
import zipfile
from pathlib import Path

parser = argparse.ArgumentParser()
parser.add_argument("preset", type=Path)
parser.add_argument("output", type=Path)
args = parser.parse_args()
preset = json.loads(args.preset.read_text(encoding="utf-8"))
args.output.parent.mkdir(parents=True, exist_ok=True)
with zipfile.ZipFile(args.output, "w", zipfile.ZIP_DEFLATED) as archive:
    archive.writestr("manifest.json", json.dumps({"formatVersion": 1, "kind": "PRESET", "application": "CharList"}))
    archive.writestr("library.json", json.dumps({"presets": [preset]}, ensure_ascii=False))
print(args.output)
