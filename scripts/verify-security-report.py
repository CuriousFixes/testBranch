"""Fail closed on missing scanner work, findings, identity drift and incomplete package coverage."""
import argparse
from collections import Counter
import datetime as dt
import hashlib
import json
from pathlib import Path
import re
from urllib.parse import unquote, urlsplit


def require(condition, message):
    if not condition: raise ValueError(message)


def read(path):
    require(path.is_file() and not path.is_symlink() and 0 < path.stat().st_size <= 67108864, 'Missing, linked or oversized security report')
    def unique(pairs):
        value = {}
        for key, item in pairs:
            require(key not in value, 'Duplicate JSON field'); value[key] = item
        return value
    return json.loads(path.read_text(encoding='utf-8-sig'), object_pairs_hook=unique,
                      parse_constant=lambda _: (_ for _ in ()).throw(ValueError('Nonfinite JSON value')))


def sha256(path): return hashlib.sha256(path.read_bytes()).hexdigest()


def purl_identity(value):
    require(type(value) is str and 0 < len(value) <= 4096 and not re.search(r'\s', value), 'Invalid Maven package URL')
    parsed = urlsplit(value)
    require(parsed.scheme == 'pkg' and not parsed.netloc and not parsed.fragment and parsed.path.startswith('maven/'), 'Expected Maven package URL')
    coordinate = parsed.path.removeprefix('maven/')
    require(coordinate.count('/') == 1 and coordinate.count('@') == 1, 'Invalid Maven coordinates')
    group, artifact_version = coordinate.split('/'); artifact, version = artifact_version.split('@')
    require(bool(group and artifact and version), 'Empty Maven coordinate')
    return unquote(group) + ':' + unquote(artifact), unquote(version)


def bom_packages(value):
    require(type(value) is dict and value.get('bomFormat') == 'CycloneDX' and value.get('specVersion') in ('1.5', '1.6'), 'Missing supported CycloneDX document')
    components = value.get('components')
    require(type(components) is list and 0 < len(components) <= 50000, 'Missing/empty BOM component inventory')
    packages = []
    for component in components:
        require(type(component) is dict, 'Invalid BOM component')
        purl = component.get('purl'); require(type(purl) is str, 'BOM component lacks a package URL')
        if not purl.startswith('pkg:maven/'): continue
        name, version = purl_identity(purl)
        require(component.get('name') == name.split(':', 1)[1] and component.get('version') == version, 'BOM coordinate/version disagrees with URL')
        if component.get('group') is not None: require(component['group'] == name.split(':', 1)[0], 'BOM namespace disagrees with URL')
        packages.append(purl)
    require(packages and len(packages) == len(set(packages)), 'Empty or duplicated Maven inventory')
    return Counter(packages)


def osv_coverage(value, bom):
    expected = bom_packages(bom)
    require(type(value) is dict and type(value.get('results')) is list and value['results'], 'Missing OSV scan results')
    scanned = []
    for result in value['results']:
        require(type(result) is dict and type(result.get('source')) is dict and result['source'].get('type') == 'sbom', 'Missing OSV BOM source')
        require(type(result['source'].get('path')) is str and 0 < len(result['source']['path']) <= 4096, 'Missing OSV source identity')
        packages = result.get('packages'); require(type(packages) is list and packages, 'Missing OSV all-packages inventory')
        for row in packages:
            require(type(row) is dict and type(row.get('package')) is dict, 'Invalid OSV package')
            package = row['package']; purl = package.get('purl'); name, version = purl_identity(purl)
            require(package.get('ecosystem') == 'Maven' and package.get('name') == name and package.get('version') == version, 'OSV coordinate disagrees with package URL')
            findings = row.get('vulnerabilities', [])
            require(findings is None or type(findings) is list, 'Invalid OSV vulnerability collection')
            require(not findings, 'OSV vulnerability findings require review')
            scanned.append(purl)
    require(Counter(scanned) == expected, 'OSV package identities do not exactly cover the BOM')
    return {'packages': len(scanned), 'findings': 0, 'exactPackageIdentityCoverage': True}


def trivy(value, image_id=None, source_hash=None):
    require(type(value) is dict and type(value.get('SchemaVersion')) is int and value['SchemaVersion'] == 2 and value.get('ArtifactType') == 'container_image', 'Missing container vulnerability report')
    version = value.get('Trivy', {}).get('Version')
    require(type(version) is str and re.fullmatch(r'\d+\.\d+\.\d+(?:[-+][\w.-]+)?', version), 'Missing scanner version')
    timestamp = value.get('CreatedAt'); require(type(timestamp) is str and len(timestamp) <= 40, 'Missing scan timestamp')
    parsed = dt.datetime.fromisoformat(timestamp.replace('Z', '+00:00')); require(parsed.tzinfo is not None, 'Scan timestamp lacks timezone')
    metadata = value.get('Metadata'); require(type(metadata) is dict, 'Missing image metadata')
    actual = metadata.get('ImageID'); require(type(actual) is str and re.fullmatch('sha256:[a-f0-9]{64}', actual), 'Missing immutable image ID')
    if image_id is not None: require(actual == image_id, 'Scanned image differs from exact input')
    if source_hash is not None:
        labels = metadata.get('ImageConfig', {}).get('config', {}).get('Labels', {})
        require(labels.get('io.curiousfixes.testbranch.image.source-sha256') == source_hash, 'Scanned image source fingerprint differs')
    results = value.get('Results'); require(type(results) is list and results, 'Missing vulnerability scan targets')
    targets = []
    for result in results:
        require(type(result) is dict and result.get('Class') in ('os-pkgs', 'lang-pkgs') and type(result.get('Type')) is str and bool(result['Type']), 'Unrecognized scan target')
        require(type(result.get('Target')) is str and result['Target'], 'Missing scan target identity')
        require(not result.get('Error'), 'Scanner target error')
        findings = result.get('Vulnerabilities', [])
        require(findings is None or type(findings) is list, 'Invalid vulnerability collection')
        require(not findings, 'Container vulnerability findings require review')
        targets.append(result['Target'])
    require(len(targets) == len(set(targets)), 'Duplicated scan targets')
    return {'image_id': actual, 'created_at': timestamp, 'findings': 0, 'scannerVersion': version, 'scanTargets': len(targets)}


def sarif(value, tool):
    require(type(value) is dict and value.get('version') == '2.1.0' and type(value.get('runs')) is list and value['runs'], 'Missing SARIF execution runs')
    for run in value['runs']:
        require(type(run) is dict and run.get('tool', {}).get('driver', {}).get('name') == tool, 'Wrong or missing analysis tool')
        require(type(run.get('results')) is list and not run['results'], 'Missing results or analysis findings require review')
        invocations = run.get('invocations'); require(type(invocations) is list and invocations, 'No analysis execution evidence')
        for invocation in invocations:
            require(type(invocation) is dict and invocation.get('executionSuccessful') is True, 'Unsuccessful analysis execution')
            require(invocation.get('exitCode') is None or type(invocation['exitCode']) is int and invocation['exitCode'] == 0, 'Analysis process failed')
            for notification in invocation.get('toolExecutionNotifications', []):
                require(notification.get('level') != 'error', 'Analysis execution reported an error')
    return {'tool': tool, 'runs': len(value['runs']), 'findings': 0, 'executionSuccessful': True}


def main():
    parser = argparse.ArgumentParser(description=__doc__); sub = parser.add_subparsers(dest='kind', required=True)
    image = sub.add_parser('trivy'); image.add_argument('report', type=Path); image.add_argument('--image-reference', type=Path, required=True); image.add_argument('--dockerfile', type=Path, required=True)
    code = sub.add_parser('sarif'); code.add_argument('reports', type=Path, nargs='+'); code.add_argument('--tool', required=True)
    bom = sub.add_parser('bom'); bom.add_argument('reports', type=Path, nargs='+')
    osv = sub.add_parser('osv'); osv.add_argument('report', type=Path); osv.add_argument('--bom', type=Path, required=True)
    args = parser.parse_args()
    if args.kind == 'trivy':
        reference = args.image_reference.read_text().strip(); require(re.fullmatch('sha256:[a-f0-9]{64}', reference), 'Invalid exact image reference')
        result = trivy(read(args.report), reference, sha256(args.dockerfile))
    elif args.kind == 'sarif': result = [sarif(read(path), args.tool) for path in args.reports]
    elif args.kind == 'osv': result = osv_coverage(read(args.report), read(args.bom))
    else: result = [{'mavenPackages': sum(bom_packages(read(path)).values())} for path in args.reports]
    print(json.dumps(result, sort_keys=True)); return 0


if __name__ == '__main__': raise SystemExit(main())
