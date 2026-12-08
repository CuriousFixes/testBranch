"""The equivalent-work selector must preserve the exact Compose override and all other arguments."""
import ast
import json
from pathlib import Path
import unittest

ROOT=Path(__file__).resolve().parents[2]
tree=ast.parse((ROOT/'scripts/observe-adoption-windows.py').read_text())
nodes=[node for node in tree.body if isinstance(node,ast.FunctionDef) and node.name in ('require','select_business_arguments')]
if len(nodes)!=2:raise RuntimeError('Missing executable selector implementation')
namespace={};exec(compile(ast.Module(body=nodes,type_ignores=[]),'actual-adoption-selector','exec'),namespace)
select=namespace['select_business_arguments']


class SelectorTests(unittest.TestCase):
    def test_original_compose_override_is_preserved_before_selector(self):
        original=['-Dspring.docker.compose.file=/owned/compose.json','-Dtest=PostgresIntegrationTests','-DargLine=owned','test']
        expected=[original[0],'-Dtest=PostgresIntegrationTests#testFindAll+testOwnerDetails',*original[2:]]
        self.assertEqual(expected,select(original,['testFindAll','testOwnerDetails']))
        self.assertEqual('-Dtest=PostgresIntegrationTests',original[1])

    def test_adapted_selector_and_clean_phase_keep_other_arguments(self):
        original=['clean','-Dtest=PostgresIntegrationTests','-DargLine=owned','test']
        selected=select(original,['testFindAll','testOwnerDetails'])
        self.assertEqual('clean',selected[0]);self.assertEqual(original[2:],selected[2:])
        self.assertEqual('-Dtest=PostgresIntegrationTests#testFindAll+testOwnerDetails',selected[1])

    def test_missing_or_ambiguous_selector_is_rejected(self):
        for arguments in (['test'],['-Dtest=first','-Dtest=second','test']):
            with self.assertRaises(RuntimeError):select(arguments,['testFindAll','testOwnerDetails'])


if __name__=='__main__':
    result=unittest.TextTestRunner(verbosity=2).run(unittest.defaultTestLoader.loadTestsFromTestCase(SelectorTests))
    summary=dict(tests=result.testsRun,failures=len(result.failures),errors=len(result.errors),skipped=len(result.skipped),passed=result.wasSuccessful() and result.testsRun==3)
    path=ROOT/'target/adoption-selector-contract-tests.json';path.parent.mkdir(exist_ok=True);path.write_text(json.dumps(summary,indent=2)+'\n')
    raise SystemExit(0 if summary['passed'] else 1)
