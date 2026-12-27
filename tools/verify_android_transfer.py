"""Run device tests, then import the device's exports into Windows SQLite.

Requires a connected emulator or device. Never resets application data.
ANDROID_SERIAL may select one device when several are connected.
"""
from pathlib import Path
import subprocess


ROOT = Path(__file__).resolve().parents[1]
ADB = ROOT / ".android-sdk/platform-tools/adb.exe"


def run(*args, **kwargs):
    return subprocess.run(args, cwd=ROOT, check=True, **kwargs)


def main():
    adb = str(ADB) if ADB.exists() else "adb"
    run(adb, "get-state")
    gradle = str(ROOT / "gradlew.bat")
    # AGP otherwise uninstalls the APKs and their outputs after connected tests.
    run(gradle, "-PenableAndroid=true", "-Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true",
        ":androidApp:connectedDebugAndroidTest", "--console=plain")
    output = ROOT / "build/android-transfer/output"
    output.mkdir(parents=True, exist_ok=True)
    for name in ("character", "preset", "backup"):
        data = run(adb, "exec-out", "run-as", "app.charlist.android", "cat",
                   f"files/android-transfer/{name}.charlist", stdout=subprocess.PIPE).stdout
        if not data.startswith(b"PK\x03\x04"):
            raise RuntimeError(f"Device did not return a ZIP package for {name}: {data[:200]!r}")
        (output / f"{name}.charlist").write_bytes(data)
    run(gradle, "-PenableAndroid=true", ":shared:verifyAndroidTransfer", "--console=plain")
    runner = "app.charlist.android.test/androidx.test.runner.AndroidJUnitRunner"
    test_class = "app.charlist.android.ProcessRestartInstrumentedTest"
    for phase, method in (("prepare", "prepareBackgroundCheckpoint"), ("verify", "verifyCheckpointAfterProcessRestart")):
        result = run(adb, "shell", "am", "instrument", "-w", "-r", "-e", "class", f"{test_class}#{method}",
                     "-e", "processRestartPhase", phase, runner, stdout=subprocess.PIPE)
        text = result.stdout.decode("utf-8", errors="replace")
        print(text)
        if "OK (1 test)" not in text:
            raise RuntimeError(f"Process restart phase failed: {phase}")
        if phase == "prepare":
            run(adb, "shell", "am", "force-stop", "app.charlist.android")


if __name__ == "__main__":
    main()
