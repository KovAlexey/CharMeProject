"""Exercise the packaged launcher and its isolated Lua child without opening a window."""
import subprocess
from pathlib import Path

root = Path(__file__).resolve().parents[1]
executable = root / "desktop/build/compose/binaries/main/app/CharList/CharList.exe"
for flag, expected in [("--lua-self-test", "LUA_OK"), ("--storage-self-test", "STORAGE_OK")]:
    result = subprocess.run([str(executable), flag], capture_output=True, timeout=15,
                            creationflags=subprocess.CREATE_NO_WINDOW)
    output = result.stdout.decode("utf-8", errors="replace")
    if result.returncode or expected not in output:
        raise SystemExit(f"Packaged runtime failed ({result.returncode}): {output}\n{result.stderr.decode('utf-8', errors='replace')}")
print("Packaged launcher, resources, SQLite, search, packages and disposable Lua worker: OK")
