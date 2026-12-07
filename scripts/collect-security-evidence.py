"""Validate actual local scans before atomically writing a scoped machine summary. Never generate release claims."""
import importlib.util
import json
from pathlib import Path
import os
import tempfile

root = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location('security_report_contract', root / 'scripts/verify-security-report.py')
contract = importlib.util.module_from_spec(spec); spec.loader.exec_module(contract)
audit = root / '.audit'
summary = {'classification': 'EXPERIMENTAL; local point-in-time scanner evidence', 'images': [], 'input_report_sha256': {}}
for name in ('postgres', 'redis', 'kafka', 'toxiproxy'):
    path = audit / f'trivy-{name}-patched.json'
    row = contract.trivy(contract.read(path)); row.update(image=name, report_sha256=contract.sha256(path))
    summary['images'].append(row)
for prefix, report, bom in (('reactor', 'osv.json', 'bom.json'), ('reference', 'reference-osv.json', 'reference/bom.json')):
    summary[prefix] = contract.osv_coverage(contract.read(audit / report), contract.read(audit / bom))
    for name in (report, bom): summary['input_report_sha256'][name] = contract.sha256(audit / name)
summary['limitations'] = ['Local image scan IDs are recorded, not asserted to be current runtime images.',
                          'No CodeQL, host, Maven runtime or build-plugin scan coverage is inferred.',
                          'No release documentation is rewritten by this collector.']
handle, name = tempfile.mkstemp(prefix='.security-summary-', suffix='.tmp', dir=audit)
try:
    with os.fdopen(handle, 'w', encoding='utf-8') as stream: json.dump(summary, stream, indent=2); stream.write('\n')
    os.replace(name, audit / 'security-summary.json')
finally:
    if Path(name).exists(): Path(name).unlink()
print(json.dumps(summary, indent=2))
