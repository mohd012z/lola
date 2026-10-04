import sys
import unittest

from lola_aura_local_image import LocalImageConfig, LocalImageProvider
from lola_aura_local_registry import register_local_image_provider
from lola_aura_seed import AuraSeed, ExecutionCapsule


class AuraLocalRegistryTests(unittest.TestCase):
    def test_healthy_provider_registers(self):
        aura = AuraSeed()
        provider = LocalImageProvider(LocalImageConfig("local-image", (sys.executable, "-c", "pass")))
        self.assertTrue(register_local_image_provider(aura, provider, quality=0.9, cost=1.0))
        selected = aura.select_provider("media.image.generate", ExecutionCapsule(goal="x", quality_floor=0.8))
        self.assertEqual(selected.provider_id, "local-image")

    def test_missing_executable_does_not_register(self):
        aura = AuraSeed()
        provider = LocalImageProvider(LocalImageConfig("local-image", ("definitely-not-a-real-lola-binary",)))
        self.assertFalse(register_local_image_provider(aura, provider))
        with self.assertRaises(LookupError):
            aura.select_provider("media.image.generate", ExecutionCapsule(goal="x"))


if __name__ == "__main__":
    unittest.main()
