"""Create a SQLDelight migration baseline using Python's bundled SQLite."""
import sqlite3
import tempfile
from pathlib import Path

root = Path(__file__).resolve().parents[1]
source = root / "shared/src/commonMain/sqldelight/app/charlist/db/Library.sq"
parser_message = "The version-1 fixture is checked in; do not overwrite it with a newer schema."
destination = root / "shared/src/desktopTest/resources/schema/1.db"
if destination.exists():
    raise SystemExit(parser_message)
destination.parent.mkdir(parents=True, exist_ok=True)
with tempfile.NamedTemporaryFile(dir=destination.parent, delete=False) as temp:
    temporary = Path(temp.name)
try:
    connection = sqlite3.connect(temporary)
    try:
        connection.executescript(source.read_text(encoding="utf-8").split("allPresets:")[0])
        connection.execute("PRAGMA user_version=1")
        connection.commit()
    finally:
        connection.close()
    temporary.replace(destination)
finally:
    temporary.unlink(missing_ok=True)
print(destination)
