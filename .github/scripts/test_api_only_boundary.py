"""Guard the API-only product boundary without contacting any transit service."""
from pathlib import Path
import unittest
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
ANDROID = "{http://schemas.android.com/apk/res/android}"


class ApiOnlyBoundaryTest(unittest.TestCase):
    def test_all_source_manifests_exclude_device_location_permissions(self):
        forbidden = {
            "android.permission.ACCESS_FINE_LOCATION",
            "android.permission.ACCESS_COARSE_LOCATION",
            "android.permission.ACCESS_BACKGROUND_LOCATION",
            "android.permission.FOREGROUND_SERVICE_LOCATION",
        }
        for module in ("androidApp", "composeApp", "core", "feature"):
            for path in (ROOT / module).rglob("AndroidManifest.xml"):
                if "build" in path.relative_to(ROOT).parts:
                    continue
                names = {node.get(ANDROID + "name") for node in ET.parse(path).getroot().iter()}
                self.assertFalse(names & forbidden, str(path.relative_to(ROOT)))

    def test_ios_does_not_describe_or_request_device_location(self):
        text = (ROOT / "iosApp/Trackr/Info.plist").read_text(encoding="utf-8")
        self.assertNotIn("NSLocation", text)
        self.assertFalse((ROOT / "composeApp/src/iosMain/kotlin/com/trackr/app/platform/IosLocationSource.kt").exists())

    def test_production_code_has_no_device_location_api(self):
        for module in ("androidApp", "composeApp", "core", "feature"):
            for path in (ROOT / module).rglob("*.kt"):
                parts = path.relative_to(ROOT).parts
                if "build" in parts or not any(part in {"main", "commonMain", "androidMain", "iosMain"} for part in parts):
                    continue
                text = path.read_text(encoding="utf-8")
                self.assertNotRegex(text, r"import (?:android\.location\.|platform\.CoreLocation\.)", str(path))
                self.assertNotIn("requestLocationUpdates(", text, str(path))
                self.assertNotIn("getCurrentLocation(", text, str(path))

    def test_city_picker_and_location_onboarding_are_retired(self):
        paths = (
            "feature/bus/src/commonMain/kotlin/com/trackr/feature/bus/citypicker/CityPickerBottomSheet.kt",
            "feature/bus/src/commonMain/kotlin/com/trackr/feature/bus/home/CityChangeConfirmation.kt",
            "feature/bus/src/commonMain/kotlin/com/trackr/feature/bus/home/LocationIssueUi.kt",
            "feature/me/src/commonMain/kotlin/com/trackr/ui/screens/me/BackgroundLocationRequester.kt",
            "core/model/src/commonMain/kotlin/com/trackr/core/model/CityChangeMode.kt",
        )
        for path in paths:
            self.assertFalse((ROOT / path).exists(), path)


if __name__ == "__main__":
    unittest.main()
