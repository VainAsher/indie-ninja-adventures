import io
import os
import shutil
import subprocess
import tempfile
import threading
import time
import unittest
from pathlib import Path
from unittest.mock import Mock, patch
from zipfile import ZipFile

from launcher import launcher
from tools.run_p0_regression_suite import CheckResult, _render_report


SAVE = '{"name":"\u96ea"}\r\n'.encode("utf-8")
# Java MessageDigest on the UTF-8 string, including CRLF.
CHECKSUM = "bf47bfca369bc9d49b17317a5dd1a148fdcfb857a4b4d428ed90e7609874a21d"


def jar_bytes(manifest):
    buffer = io.BytesIO()
    with ZipFile(buffer, "w") as jar:
        jar.writestr("META-INF/MANIFEST.MF", manifest)
    return buffer.getvalue()


class LauncherTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.directory = Path(temporary.name)
        self.app = launcher.LauncherApp.__new__(launcher.LauncherApp)
        self.app.root = Mock()
        self.app._active_slot_dir = lambda: self.directory
        self.app._refresh_saves_display = Mock()
        self.app._refresh_slot_badges = Mock()

    def test_read_jar_version(self):
        jar = self.directory / "client.jar"
        jar.write_bytes(jar_bytes("Manifest-Version: 1.0\r\nImplementation-Version: 0.13.35\r\n\r\n"))
        self.assertEqual(launcher._read_jar_version(jar), "0.13.35")
        jar.write_bytes(jar_bytes("Manifest-Version: 1.0\r\n\r\n"))
        self.assertIsNone(launcher._read_jar_version(jar))
        jar.write_bytes(b"broken jar")
        self.assertIsNone(launcher._read_jar_version(jar))

    def test_save_checksum_matches_java_utf8_sha256(self):
        self.assertEqual(launcher._compute_save_checksum(SAVE), CHECKSUM)

    def test_restore_replaces_stale_checksum_with_or_without_backup_sidecar(self):
        backup = self.directory / "backup.json"
        backup.write_bytes(SAVE)
        self.app._backups_tree = Mock()
        self.app._backups_tree.selection.return_value = [str(backup)]
        self.app._backup_save_now = Mock()
        for backup_checksum in (None, CHECKSUM, "wrong"):
            with self.subTest(backup_checksum=backup_checksum), patch.object(launcher, "messagebox"):
                if backup_checksum:
                    backup.with_suffix(".sha256").write_text(backup_checksum, encoding="ascii")
                checksum = self.directory / "savegame.sha256"
                checksum.write_bytes(b"stale")
                self.app._restore_selected_backup()
                self.assertEqual((self.directory / "savegame.json").read_bytes(), SAVE)
                self.assertEqual(checksum.read_bytes(), CHECKSUM.encode("ascii"))

    def test_delete_removes_both_files_and_backs_up_checksum(self):
        save = self.directory / "savegame.json"
        checksum = save.with_suffix(".sha256")
        save.write_bytes(SAVE)
        checksum.write_bytes(CHECKSUM.encode("ascii"))
        with patch.object(launcher, "messagebox"):
            self.app._delete_save()
        self.assertFalse(save.exists())
        self.assertFalse(checksum.exists())
        backup, = (self.directory / "backups").glob("*.json")
        self.assertEqual(backup.read_bytes(), SAVE)
        self.assertEqual(backup.with_suffix(".sha256").read_bytes(), CHECKSUM.encode("ascii"))

    def test_restore_preserves_previous_pair_on_sidecar_write_failure(self):
        self._assert_failed_restore_preserves_pair(
            patch.object(Path, "write_text", side_effect=OSError("sidecar write failed"))
        )

    def test_restore_rolls_back_json_on_sidecar_replace_failure(self):
        replace = os.replace

        def fail_sidecar(source, target):
            if Path(target).name == "savegame.sha256":
                raise OSError("sidecar replace failed")
            return replace(source, target)

        self._assert_failed_restore_preserves_pair(patch.object(os, "replace", fail_sidecar))

    def _assert_failed_restore_preserves_pair(self, failure):
        backup = self.directory / "backup.json"
        backup.write_bytes(SAVE)
        save = self.directory / "savegame.json"
        checksum = save.with_suffix(".sha256")
        save.write_bytes(b"previous save")
        checksum.write_bytes(b"previous checksum")
        before = set(self.directory.iterdir())
        self.app._backups_tree = Mock()
        self.app._backups_tree.selection.return_value = [str(backup)]
        self.app._backup_save_now = Mock()
        with patch.object(launcher, "messagebox") as dialog, failure:
            self.app._restore_selected_backup()
        self.assertEqual(save.read_bytes(), b"previous save")
        self.assertEqual(checksum.read_bytes(), b"previous checksum")
        self.assertEqual(set(self.directory.iterdir()), before)
        dialog.showerror.assert_called_once()
        dialog.showinfo.assert_not_called()

    def test_held_update_lock_leaves_directory_untouched(self):
        for name in (".update.lock", launcher.CLIENT_JAR_NAME, launcher.SERVER_JAR_NAME,
                     launcher.VERSION_FILE, f"{launcher.CLIENT_JAR_NAME}.new"):
            (self.directory / name).write_bytes(name.encode())
        before = {path.name: path.read_bytes() for path in self.directory.iterdir()}
        self.app._stage_release_jar = Mock(side_effect=OSError("unexpected download"))
        asset = {"browser_download_url": "https://example.test/game.jar"}
        with patch.object(launcher, "_get_base_dir", return_value=self.directory):
            self.app._download_jars_only_worker({"tag_name": "v2.0"}, asset, asset)
        self.app._stage_release_jar.assert_not_called()
        self.assertEqual({path.name: path.read_bytes() for path in self.directory.iterdir()}, before)
        self.assertEqual(self.app.root.after.call_args.args[1:], (
            self.app._on_download_error, "Another launcher is updating",
        ))

    def test_dev_jar_redirect_requires_checkout_and_newer_pair(self):
        names = (launcher.CLIENT_JAR_NAME, launcher.SERVER_JAR_NAME)
        build = self.directory / "local" / "indie-ninja-builds"
        redirected = tuple(build / module / "libs" / name
                           for module, name in zip(("client", "server"), names))
        for case in ("eligible", "frozen", "configured", "other checkout", "outside OneDrive",
                     "missing server", "stale server"):
            with self.subTest(case=case):
                checkout = self.directory / ("repos" if case == "outside OneDrive" else "OneDrive")
                base = checkout / "another" if case == "other checkout" else checkout
                base.mkdir(parents=True, exist_ok=True)
                installed = tuple(base / name for name in names)
                for path in installed:
                    path.touch()
                    os.utime(path, (100, 100))
                for path in redirected:
                    path.parent.mkdir(parents=True, exist_ok=True)
                    path.touch()
                    os.utime(path, (200, 200))
                if case == "missing server":
                    redirected[1].unlink()
                if case == "stale server":
                    os.utime(redirected[1], (100, 100))
                config = {"game_dir": str(base)} if case == "configured" else {}
                with (
                    patch.object(launcher, "__file__", str(checkout / "launcher" / "launcher.py")),
                    patch.object(launcher.sys, "frozen", case == "frozen", create=True),
                    patch.object(launcher, "_read_launcher_config", return_value=config),
                    patch.object(launcher, "_get_base_dir", return_value=base),
                    patch.dict(os.environ, {"LOCALAPPDATA": str(build.parent)}),
                ):
                    actual = launcher._get_client_jar(), launcher._get_server_jar()
                self.assertEqual(actual, redirected if case == "eligible" else installed)

    def test_stale_update_lock_is_reclaimed_and_released(self):
        lock = self.directory / ".update.lock"
        lock.touch()
        old = time.time() - 31 * 60
        os.utime(lock, (old, old))
        self.app._stage_release_jar = Mock(
            side_effect=lambda _asset, _assets, destination: destination.write_bytes(b"new")
        )
        self.app._download_cancel = threading.Event()
        self.app._sync_player_expectations = Mock(return_value=(True, ""))
        asset = {"browser_download_url": "https://example.test/game.jar"}
        with patch.object(launcher, "_get_base_dir", return_value=self.directory):
            self.app._download_jars_only_worker({"tag_name": "v2.0"}, asset, asset)
        self.assertEqual({path.name for path in self.directory.iterdir()}, {
            launcher.CLIENT_JAR_NAME, launcher.SERVER_JAR_NAME, launcher.VERSION_FILE,
        })
        for call in self.app._stage_release_jar.call_args_list:
            destination = call.args[2]
            self.assertNotIn(destination.name, (
                f"{launcher.CLIENT_JAR_NAME}.new", f"{launcher.SERVER_JAR_NAME}.new",
            ))
        self.assertEqual(self.app.root.after.call_args.args[1], self.app._on_download_done)

    def test_update_lock_retries_if_owner_releases_during_inspection(self):
        lock = self.directory / ".update.lock"
        lock.touch()
        original_stat = Path.stat

        def stat(path, *args, **kwargs):
            if path == lock:
                lock.unlink()
                raise FileNotFoundError(lock)
            return original_stat(path, *args, **kwargs)

        with patch.object(Path, "stat", stat):
            owner = launcher._acquire_update_lock(lock)
        os.close(owner)
        self.assertTrue(lock.is_file())

    def test_second_updater_is_blocked_during_sync_to_original_game_dir(self):
        other_dir = self.directory / "newly-configured"
        other_dir.mkdir()
        active_dir = self.directory
        second = launcher.LauncherApp.__new__(launcher.LauncherApp)
        second.root = Mock()
        second._stage_release_jar = Mock(side_effect=OSError("unexpected download"))
        self.app._download_cancel = threading.Event()
        asset = {"browser_download_url": "https://example.test/game.jar"}

        def switch_dir_on_stage(_asset, _assets, path):
            nonlocal active_dir
            path.write_bytes(b"new")
            active_dir = other_dir

        def download_doc(request, **_kwargs):
            self.assertIn("/v2.0/", request.full_url)
            with patch.object(launcher, "_get_base_dir", return_value=self.directory):
                second._download_jars_only_worker({"tag_name": "v3.0"}, asset, asset)
            return io.BytesIO(b"release v2.0 expectations")

        self.app._stage_release_jar = Mock(side_effect=switch_dir_on_stage)
        with (
            patch.object(launcher, "_get_base_dir", side_effect=lambda: active_dir),
            patch.object(launcher.urllib.request, "urlopen", side_effect=download_doc),
        ):
            self.app._download_jars_only_worker({"tag_name": "v2.0"}, asset, asset)
        second._stage_release_jar.assert_not_called()
        self.assertEqual(second.root.after.call_args.args[1:], (
            second._on_download_error, "Another launcher is updating",
        ))
        self.assertEqual(
            (self.directory / launcher.PLAYER_EXPECTATIONS_REL_PATH).read_bytes(),
            b"release v2.0 expectations",
        )
        self.assertEqual(list(other_dir.iterdir()), [])
        self.assertFalse((self.directory / ".update.lock").exists())

    def test_non_object_config_is_ignored_with_cached_game_dir(self):
        checkout = self.directory / "OneDrive"
        checkout.mkdir()
        config = checkout / "launcher_config.json"
        with (
            patch.object(launcher, "__file__", str(checkout / "launcher" / "launcher.py")),
            patch.object(launcher, "_GAME_DIR", checkout),
            patch.object(launcher, "_get_launcher_config_path", return_value=config),
            patch.dict(os.environ, {"LOCALAPPDATA": str(self.directory)}),
        ):
            for invalid in ("null", "[]", '"directory"', "42"):
                with self.subTest(config=invalid):
                    config.write_text(invalid, encoding="utf-8")
                    self.assertEqual(launcher._get_client_jar(), checkout / launcher.CLIENT_JAR_NAME)

    def test_failed_second_download_keeps_both_jars_and_version(self):
        version = self.directory / launcher.VERSION_FILE
        version.write_bytes(b'{"version":"1.0"}')
        server = self.directory / launcher.SERVER_JAR_NAME
        client = self.directory / launcher.CLIENT_JAR_NAME
        server.write_bytes(b"old server")
        client.write_bytes(b"old client")
        response = io.BytesIO(jar_bytes("Manifest-Version: 1.0\r\n\r\n"))
        response.headers = {}
        asset = {"browser_download_url": "https://example.test/game.jar"}
        self.app._download_cancel = threading.Event()
        self.app._status_var = Mock()
        self.app._progress_var = Mock()
        self.app._sync_player_expectations = Mock()
        with (
            patch.object(launcher, "_get_base_dir", return_value=self.directory),
            patch.object(launcher.urllib.request, "urlopen", side_effect=[response, OSError("failed")]),
        ):
            self.app._download_jars_only_worker({"tag_name": "v2.0"}, asset, asset)
        self.assertEqual(server.read_bytes(), b"old server")
        self.assertEqual(client.read_bytes(), b"old client")
        self.assertEqual(version.read_bytes(), b'{"version":"1.0"}')
        self.assertEqual(list(self.directory.glob("*.new")), [])
        self.assertFalse((self.directory / ".update.lock").exists())
        self.assertEqual(self.app.root.after.call_args.args[1], self.app._on_download_error)

    def test_skipped_required_check_cannot_report_pass(self):
        skipped = CheckResult("Data Integrity", [], self.directory, 0, 0, "missing", skipped=True)
        self.assertIn("Overall: **FAIL**", _render_report([skipped], "today"))


@unittest.skipUnless(os.name == "nt" and shutil.which("powershell") and shutil.which("javac"),
                     "requires Windows PowerShell and a JDK")
class BuildGameTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        temporary = tempfile.TemporaryDirectory()
        cls.addClassCleanup(temporary.cleanup)
        cls.directory = Path(temporary.name)
        repo = Path(__file__).resolve().parents[2]
        (cls.directory / "tools").mkdir()
        cls.script = cls.directory / "tools" / "build-game.ps1"
        shutil.copyfile(repo / "tools" / cls.script.name, cls.script)
        wrapper = cls.directory / "java" / "gradle" / "wrapper"
        wrapper.mkdir(parents=True)
        shutil.copyfile(repo / "java" / "gradlew.bat", cls.directory / "java" / "gradlew.bat")
        source = cls.directory / "GradleWrapperMain.java"
        source.write_text("""
package org.gradle.wrapper;
public class GradleWrapperMain {
    public static void main(String[] args) {
        for (String arg : args) System.out.println("WRAPPER ARG [" + arg + "]");
        if (java.util.Arrays.asList(args).contains("-Pfail=true")) System.exit(7);
    }
}
""", encoding="ascii")
        subprocess.run(["javac", "-d", str(cls.directory), str(source)], check=True)
        entry = "org/gradle/wrapper/GradleWrapperMain.class"
        with ZipFile(wrapper / "gradle-wrapper.jar", "w") as jar:
            jar.write(cls.directory / entry, entry)
        (cls.directory / "version.json").write_text('{"version":"1.0"}', encoding="ascii")
        for name in (launcher.CLIENT_JAR_NAME, launcher.SERVER_JAR_NAME):
            (cls.directory / name).write_bytes(jar_bytes("Implementation-Version: 1.0\r\n\r\n"))

    def run_build(self, *args):
        return subprocess.run(
            ["powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", str(self.script), *args],
            capture_output=True, text=True, timeout=30,
        )

    def test_build_passes_literal_property_and_checks_wrapper_exit_status(self):
        property_arg = '-Plabel=a&b|c^d%PATH%!e "quoted"'
        success = self.run_build(property_arg)
        self.assertEqual(success.returncode, 0, success.stdout + success.stderr)
        self.assertIn(f"WRAPPER ARG [{property_arg}]", success.stdout)
        self.assertIn("ninja-client-all.jar | version 1.0", success.stdout)
        failure = self.run_build(property_arg, "-Pfail=true")
        self.assertEqual(failure.returncode, 1, failure.stdout + failure.stderr)
        self.assertIn(f"WRAPPER ARG [{property_arg}]", failure.stdout)
        self.assertNotIn("ninja-client-all.jar | version", failure.stdout)

    def test_build_rejects_missing_or_invalid_console_value_before_gradle(self):
        for tail in ((), ("--bogus-flag",)):
            with self.subTest(tail=tail):
                result = self.run_build("--console", *tail)
                self.assertEqual(result.returncode, 1, result.stdout + result.stderr)
                self.assertIn("--console", result.stderr)
                self.assertNotIn("WRAPPER ARG", result.stdout)
                self.assertNotIn("ninja-client-all.jar | version", result.stdout)
