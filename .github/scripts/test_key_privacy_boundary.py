"""Configured credentials must remain local to this installation."""
from pathlib import Path
import unittest
import xml.etree.ElementTree as ET
ROOT = Path(__file__).resolve().parents[2]
class KeyPrivacyBoundaryTest(unittest.TestCase):
    def test_transfer_only_includes_the_application_database(self):
        resources = ROOT / 'androidApp/src/main/res/xml'
        full = ET.parse(resources / 'backup_rules.xml').getroot()
        extraction = ET.parse(resources / 'data_extraction_rules.xml').getroot()
        for section in (full, extraction.find('cloud-backup'), extraction.find('device-transfer')):
            self.assertEqual([(e.tag,e.get('domain'),e.get('path')) for e in section], [('include','database','trackr.db')])
    def test_settings_and_sessions_are_not_included(self):
        for filename in ('backup_rules.xml','data_extraction_rules.xml'):
            text=(ROOT/'androidApp/src/main/res/xml'/filename).read_text(encoding='utf8')
            self.assertNotIn('preferences_pb',text)
            self.assertNotIn('tracking_session',text)
if __name__ == '__main__': unittest.main()
