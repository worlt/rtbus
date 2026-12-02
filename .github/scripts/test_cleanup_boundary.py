"""API-only application boundaries."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2]


def production_kotlin():
    for module in ("androidApp", "composeApp", "core", "feature"):
        for path in (ROOT / module).rglob("*.kt"):
            parts = path.relative_to(ROOT).parts
            if "build" not in parts and {"main", "commonMain", "androidMain", "iosMain"}.intersection(parts):
                yield path


class CleanupBoundaryTest(unittest.TestCase):
    def test_favorites_file_transfer_is_removed_end_to_end(self):
        forbidden = ("FavoritesBackup", "FavoritesFileTransfer", "FavoritesImportResult", "canTransferFavorites", "favoritesTransferBusy")
        for path in production_kotlin():
            text = path.read_text(encoding="utf-8")
            for symbol in forbidden:
                self.assertNotIn(symbol, text, str(path.relative_to(ROOT)))

    def test_network_has_no_region_discovery_services(self):
        for path in production_kotlin():
            text = path.read_text(encoding="utf-8")
            self.assertNotIn("core.network.json", text, str(path))
            self.assertNotIn("resolveCityByLocation", text, str(path))
            self.assertNotIn("resolveDistrictByLocation", text, str(path))
            self.assertNotIn("isCityReachable", text, str(path))
        self.assertFalse((ROOT / "core/data/src/commonMain/kotlin/com/trackr/core/data/repository/BoardingTrace.kt").exists())

    def test_favorites_backup_resources_are_not_packaged(self):
        resources = ROOT / "feature/me/src/commonMain/composeResources"
        self.assertFalse(list(resources.rglob("favorites_backup.xml")))
        for path in resources.rglob("*.xml"):
            text = path.read_text(encoding="utf-8")
            self.assertNotIn("me_favorites_export", text, str(path))
            self.assertNotIn("me_favorites_import", text, str(path))


if __name__ == "__main__":
    unittest.main()
