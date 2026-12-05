import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import poc


class ProviderPocTests(unittest.TestCase):
    def test_normalize_preserves_raw_prices_and_provider_metadata(self):
        rows = poc.normalize(
            "TWELVE_DATA", "AAPL", "equity-us-1",
            [{"datetime": "2026-12-04", "open": "10", "high": "12",
              "low": "9", "close": "11", "volume": "100"}],
            {"currency": "USD", "mic_code": "XNAS"},
            "2026-12-05T00:00:00+00:00",
        )
        self.assertEqual(len(rows), 1)
        self.assertEqual(rows[0]["price_basis"], "RAW")
        self.assertEqual(rows[0]["currency"], "USD")
        self.assertEqual(rows[0]["mic"], "XNAS")
        self.assertEqual(rows[0]["close"], "11")

    def test_quality_detects_duplicate_dates_and_invalid_ohlc(self):
        sample = {
            "date": "2026-12-04", "open": "10", "high": "9",
            "low": "8", "close": "8.5", "currency": "EUR", "mic": "XPAR",
        }
        result = poc.quality([sample, sample], "EUR", "XPAR")
        self.assertEqual(result["duplicate_dates"], 1)
        self.assertEqual(result["invalid_ohlc"], 2)
        self.assertTrue(result["currency_match"])
        self.assertTrue(result["mic_match"])

    def test_quality_flags_currency_and_mic_mismatch(self):
        sample = {
            "date": "2026-12-04", "open": "10", "high": "12",
            "low": "9", "close": "11", "currency": "USD", "mic": "XNAS",
        }
        result = poc.quality([sample], "EUR", "XPAR")
        self.assertFalse(result["currency_match"])
        self.assertFalse(result["mic_match"])


if __name__ == "__main__":
    unittest.main()
