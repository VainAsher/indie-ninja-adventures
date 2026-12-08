import io
import tempfile
import threading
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
        self.assertEqual(self.app.root.after.call_args.args[1], self.app._on_download_error)

    def test_skipped_required_check_cannot_report_pass(self):
        skipped = CheckResult("Data Integrity", [], self.directory, 0, 0, "missing", skipped=True)
        self.assertIn("Overall: **FAIL**", _render_report([skipped], "today"))
