"""Roda os testes e grava um JUnit XML só com a biblioteca padrão. Em projetos reais, use pytest --junitxml."""
import sys
import unittest
import xml.etree.ElementTree as xml

import test_preco


class Relatorio(unittest.TextTestResult):
    casos = []

    def startTest(self, teste):
        super().startTest(teste)
        classe, nome = teste.id().rsplit(".", 1)
        self.casos.append(xml.Element("testcase", classname=classe, name=nome))

    def addFailure(self, teste, erro):
        super().addFailure(teste, erro)
        xml.SubElement(self.casos[-1], "failure")

    def addError(self, teste, erro):
        super().addError(teste, erro)
        xml.SubElement(self.casos[-1], "error")


suite = unittest.defaultTestLoader.loadTestsFromModule(test_preco)
resultado = unittest.TextTestRunner(resultclass=Relatorio).run(suite)
raiz = xml.Element("testsuite")
raiz.extend(Relatorio.casos)
xml.ElementTree(raiz).write("junit.xml", encoding="utf-8", xml_declaration=True)
sys.exit(0 if resultado.wasSuccessful() else 1)
