import unittest

from lola_aura_mnn_contract import TensorContract, build_model_contract, compare_contracts


class AuraMnnContractTests(unittest.TestCase):
    def tensor(self, name="latent", dims=(1, 4, 64, 64)):
        return TensorContract(name, dims, 0, 2, 32, 1)

    def test_canonical_contract_is_deterministic(self):
        a = build_model_contract((self.tensor("b"), self.tensor("a")), (self.tensor("out"),))
        b = build_model_contract((self.tensor("a"), self.tensor("b")), (self.tensor("out"),))
        self.assertEqual(a.canonical_json(), b.canonical_json())
        self.assertEqual(a.sha256(), b.sha256())
        self.assertEqual(len(a.sha256()), 64)

    def test_exact_observed_contract_is_accepted(self):
        expected = build_model_contract((self.tensor(),), (self.tensor("out"),))
        ok, reasons = compare_contracts(expected, expected)
        self.assertTrue(ok)
        self.assertEqual(reasons, ())

    def test_shape_drift_is_rejected(self):
        expected = build_model_contract((self.tensor(),), (self.tensor("out"),))
        observed = build_model_contract((self.tensor(dims=(1, 4, 96, 96)),), (self.tensor("out"),))
        ok, reasons = compare_contracts(expected, observed)
        self.assertFalse(ok)
        self.assertIn("model_tensor_contract_mismatch", reasons)

    def test_invalid_dimension_fails_closed(self):
        contract = build_model_contract((self.tensor(dims=(1, 0, 64, 64)),), (self.tensor("out"),))
        reasons = contract.validate()
        self.assertTrue(any("tensor_dimension_invalid" in reason for reason in reasons))

    def test_missing_io_fails_closed(self):
        contract = build_model_contract((), ())
        self.assertIn("model_inputs_missing", contract.validate())
        self.assertIn("model_outputs_missing", contract.validate())

    def test_duplicate_name_fails_closed(self):
        contract = build_model_contract((self.tensor("same"), self.tensor("same")), (self.tensor("out"),))
        self.assertTrue(any("duplicate_tensor_name" in reason for reason in contract.validate()))


if __name__ == "__main__":
    unittest.main()
