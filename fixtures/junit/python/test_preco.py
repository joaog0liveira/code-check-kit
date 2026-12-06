import unittest

from preco import total


class PrecoTest(unittest.TestCase):
    def test_multiplica(self):
        self.assertEqual(30, total(10, 3))

    def test_recusa_negativo(self):
        with self.assertRaises(ValueError):
            total(-1, 1)
