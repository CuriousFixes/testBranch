"""Qualify one pinned external application against an already verified unpublished bundle."""
import argparse
import importlib.util
import json
from pathlib import Path
import shutil
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]


def require(condition, message):
    if not condition:
        raise ValueError(message)


def module(name):
    spec = importlib.util.spec_from_file_location(name.replace('-', '_'), ROOT/'scripts'/name)
    result = importlib.util.module_from_spec(spec); spec.loader.exec_module(result); return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('application', choices=('petclinic', 'jhipster', 'kafka-microservices'))
    parser.add_argument('--preview', type=Path, required=True)
    parser.add_argument('--destination', type=Path, required=True)
    args = parser.parse_args()
    preview = args.preview.resolve(); destination = args.destination.resolve()
    require(destination.is_relative_to((ROOT/'.audit').resolve()), 'Keep worktrees and evidence in ignored .audit')
    artifacts = module('verify-preview-artifacts.py'); forks = module('qualify-versioned-forks.py')
    manifest = artifacts.read_manifest(preview/'candidate.json'); record = artifacts.read_manifest(preview/'bundle.json')
    require(manifest.get('completed') is True and manifest.get('published') is False, 'Require completed unpublished artifacts')
    require(manifest['sourceCommit'] == subprocess.check_output(['git','rev-parse','HEAD'],cwd=ROOT,text=True).strip(),
            'Observer checkout and candidate source must match')
    bundle = preview/record['bundle']; artifacts.validate_bundle(bundle, manifest, record, (preview/'candidate.json').read_bytes())
    require(bundle.with_suffix('.zip.sha256').read_text() == record['sha256']+'  '+bundle.name+'\n', 'Checksum sidecar mismatch')
    repository_source = preview/('repository' if (preview/'repository').is_dir() else 'maven-repository')
    artifacts.validate_repository(repository_source, manifest)
    forks.private_directory(destination)
    metadata = next(row for row in json.loads((ROOT/'docs/evidence/advanced/adoption-patches.json').read_text()) if row['application']==args.application)
    # Immutable images came from the candidate's actual consumer, before its verified teardown.
    observations = json.loads((preview/'probe-forks2-attempt1/pre-teardown-snapshots.json').read_text())
    images = []
    for name, port in [('postgres','5432/tcp'),('kafka','9092/tcp'),('redis','6379/tcp')]:
        identities = {row['imageId'] for row in observations.values() if port in row['ports']}
        require(len(identities)==1, 'Missing or ambiguous observed image for '+name)
        images.append(dict(name=name,imageId=identities.pop()))
    image_evidence = destination/'runtime-image-reference.json'
    image_evidence.write_text(json.dumps(dict(windowsImages=images, platform=sys.platform,
        sourceCommit=manifest['sourceCommit'], scope='Legacy windowsImages key; exact candidate consumer observations, not a scan'),indent=2)+'\n')
    # Only third-party entries may be cached. Own preview artifacts enter adapted repositories solely from the bundle.
    cache = destination/'third-party-cache'; cache.mkdir()
    for path in (Path.home()/'.m2/repository').rglob('*'):
        if not path.is_file() or path.is_symlink(): continue
        relative = path.relative_to(Path.home()/'.m2/repository')
        if relative.as_posix().startswith('io/curiousfixes/'): continue
        target = cache/relative; target.parent.mkdir(parents=True,exist_ok=True); shutil.copyfile(path,target)
    settings = destination/'settings.xml'; module('prepare-developer-preview.py').settings(settings,cache)
    base = destination/'upstream'
    subprocess.run(['git','init',str(base)],check=True)
    subprocess.run(['git','remote','add','origin',metadata['upstream']],cwd=base,check=True)
    subprocess.run(['git','fetch','--depth=1','origin',metadata['upstream_commit']],cwd=base,check=True)
    subprocess.run(['git','checkout','--detach','FETCH_HEAD'],cwd=base,check=True)
    if args.application in ('petclinic','jhipster'):
        subprocess.run(['docker','pull','postgres:'+('17.5' if args.application=='petclinic' else '17.4')],check=True)
    result = dict(sourceCommit=manifest['sourceCommit'],version=manifest['version'],application=args.application,
                  upstreamCommit=metadata['upstream_commit'],completed=False,attempts=[])
    for mode in ('original','adapted'):
        checkout = destination/(mode+'-checkout')
        subprocess.run(['git','worktree','add','--detach',str(checkout),metadata['upstream_commit']],cwd=base,check=True)
        repository = destination/(mode+'-repository')
        if mode=='adapted':
            shutil.copytree(repository_source,repository); artifacts.validate_repository(repository,manifest)
            subprocess.run([sys.executable,'-I',str(ROOT/'scripts/prepare-adoption.py'),args.application,str(checkout),
                            '--library-version',manifest['version']],check=True)
        else: repository.mkdir()
        output = destination/(mode+'-attempt1')
        command = [sys.executable,'-I',str(ROOT/'scripts/observe-adoption-windows.py'),args.application,mode,str(checkout),str(output),
                   '--maven-repository',str(repository),'--maven-settings',str(settings)]
        if mode=='adapted': command += ['--library-version',manifest['version'],'--library-artifact-evidence',str(preview/'candidate.json'),
                                       '--image-evidence',str(image_evidence)]
        with (destination/(mode+'-observer.log')).open('wb') as log:
            code = subprocess.call(command,stdout=log,stderr=subprocess.STDOUT)
        state = dict(mode=mode,exitCode=code,summary=str(output/'summary.json'))
        result['attempts'].append(state)
        (destination/'result.json').write_text(json.dumps(result,indent=2)+'\n')
        require(code==0, 'External application attempt failed or was blocked; original evidence retained')
        summary=json.loads((output/'summary.json').read_text())
        require(summary.get('complete') is True and summary.get('commandExit')==0 and summary.get('cleanupErrors')==[],
                'Application or exact owned cleanup incomplete')
        require(summary.get('launcherStillAlive') is False, 'Owned Maven process remains active')
        if mode=='adapted': require(summary['testbranchLibrarySourceCommit']==manifest['sourceCommit'], 'Wrong library source')
    result['completed']=True; (destination/'result.json').write_text(json.dumps(result,indent=2)+'\n')
    print(json.dumps(result,indent=2))


if __name__=='__main__': main()
