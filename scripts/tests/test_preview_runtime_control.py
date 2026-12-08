"""Validate the pinned sidecar's actual response contract without launching infrastructure."""
import importlib.util
import json
from pathlib import Path
import unittest

ROOT=Path(__file__).resolve().parents[2]
spec=importlib.util.spec_from_file_location('runtime_control',ROOT/'scripts/consume-preview-bundle.py')
control=importlib.util.module_from_spec(spec);spec.loader.exec_module(control)


class ControlTests(unittest.TestCase):
    def test_actual_pinned_source_build_version_is_accepted(self):
        self.assertEqual('git',control.control_version(200,b'{"version":"git"}'))

    def test_unrelated_release_or_payload_version_is_rejected(self):
        for version in ('2.12.0','PRIVATE_PASSWORD','git-secret',None,17):
            with self.assertRaises(ValueError):control.control_version(200,json.dumps(dict(version=version)).encode())

    def test_failed_http_status_is_rejected(self):
        for status in (0,201,403,503):
            with self.assertRaises(ValueError):control.control_version(status,b'{"version":"git"}')

    def test_body_size_boundary_is_enforced(self):
        body=b'{"version":"git"}';body+=b' '*(4096-len(body))
        self.assertEqual('git',control.control_version(200,body))
        with self.assertRaises(ValueError):control.control_version(200,body+b' ')

    def test_malformed_and_nonobject_bodies_are_rejected(self):
        for body in (b'',b'{',b'null',b'[]',b'"git"',b'{}'):
            with self.assertRaises(ValueError):control.control_version(200,body)

    def test_unselected_fields_are_never_returned_as_public_metadata(self):
        body=b'{"version":"git","requestId":"PRIVATE_ID","payload":"PRIVATE_DATA"}'
        self.assertEqual('git',control.control_version(200,body))


if __name__=='__main__':
    result=unittest.TextTestRunner(verbosity=2).run(unittest.defaultTestLoader.loadTestsFromTestCase(ControlTests))
    summary=dict(tests=result.testsRun,failures=len(result.failures),errors=len(result.errors),skipped=len(result.skipped),passed=result.wasSuccessful() and result.testsRun==6)
    path=ROOT/'target/preview-runtime-control-tests.json';path.parent.mkdir(exist_ok=True);path.write_text(json.dumps(summary,indent=2)+'\n')
    raise SystemExit(0 if summary['passed'] else 1)
