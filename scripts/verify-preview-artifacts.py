"""Validate the exact 33-file developer-preview repository. Structural controls do not replace executed consumers."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import stat
from xml.etree import ElementTree as ET
from zipfile import ZipFile

API = {'core':'core/WorkerEnvironment','postgres':'postgres/PostgreSqlTestBranch','junit5':'junit5/TestBranchEnvironment',
       'spring-boot':'spring/boot/TestBranchSpringEnvironment','redis':'redis/RedisTestBranch','kafka':'kafka/KafkaTestBranch',
       'coordinator':'coordinator/PostgreSqlCoordinator','maven-extension':'maven/TestBranchLifecycleParticipant'}
NS={'m':'http://maven.apache.org/POM/4.0.0'}


def require(condition,message):
    if not condition:raise ValueError(message)


def digest(path):return hashlib.sha256(path.read_bytes()).hexdigest()


def read_manifest(path):
    require(path.is_file() and not path.is_symlink() and 0<path.stat().st_size<=1048576,'Missing or oversized candidate manifest')
    def unique(pairs):
        value={}
        for key,item in pairs:
            require(key not in value,'Duplicate manifest field');value[key]=item
        return value
    return json.loads(path.read_text(encoding='utf-8'),object_pairs_hook=unique,parse_constant=lambda _:(_ for _ in ()).throw(ValueError('Nonfinite manifest value')))


def expected_artifacts(version):
    require(type(version) is str and re.fullmatch(r'0\.1\.0-preview\.[1-9][0-9]{0,5}',version),'Invalid explicit preview version')
    rows=[]
    for artifact in ('testbranch-parent',)+tuple('testbranch-'+name for name in API):
        for classifier,kind in ((None,'pom'),) if artifact=='testbranch-parent' else ((None,'pom'),(None,'jar'),('sources','jar'),('javadoc','jar')):
            suffix=('-'+classifier if classifier else '')+'.'+kind
            path=f'io/curiousfixes/{artifact}/{version}/{artifact}-{version}{suffix}'
            coordinates=dict(groupId='io.curiousfixes',artifactId=artifact,version=version,type=kind,classifier=classifier)
            rows.append(dict(path=path,coordinates=coordinates))
    return rows


def archive_contents(path,artifact,classifier,version):
    symbol='io/curiousfixes/testbranch/'+API[artifact.removeprefix('testbranch-')]
    with ZipFile(path) as jar:
        names=jar.namelist();require(len(names)==len(set(names)) and len(names)<=10000,'Duplicated or excessive archive entries')
        require(sum(entry.file_size for entry in jar.infolist())<=67108864,'Oversized archive contents')
        require(all(not name.startswith('/') and '\\' not in name and re.match('[a-zA-Z]:',name) is None and '..' not in Path(name).parts and not stat.S_ISLNK(entry.external_attr>>16) for name,entry in zip(names,jar.infolist())),'Unsafe archive path or link')
        require(jar.testzip() is None,'Corrupt archive checksum')
        if classifier=='sources':
            required=[symbol+'.java'];require(required[0] in names and len(jar.read(required[0]))>64,'Expected API source missing')
        elif classifier=='javadoc':
            required=['index.html',symbol+'.html']
            require(all(name in names and b'<html' in jar.read(name).lower() and len(jar.read(name))>100 for name in required),'Expected API documentation missing')
        else:
            required=[symbol+'.class'];require(required[0] in names,'Expected API bytecode missing')
            classes=[name for name in names if name.endswith('.class')]
            require(classes and all(len(jar.read(name))>=8 and jar.read(name).startswith(bytes.fromhex('cafebabe')) for name in classes),'Invalid class bytecode')
            require(int.from_bytes(jar.read(required[0])[6:8],'big')==65,'Preview must target Java21')
            metadata='META-INF/maven/io.curiousfixes/'+artifact+'/pom.properties'
            require(metadata in names,'Embedded Maven coordinate identity missing')
            pairs=[line.split('=',1) for line in jar.read(metadata).decode('utf-8').splitlines() if '=' in line and not line.startswith(('#','!'))]
            require(len(pairs)==3 and dict(pairs)==dict(groupId='io.curiousfixes',artifactId=artifact,version=version),'Embedded Maven coordinates disagree')
        return dict(requiredEntries=required,entryCount=len(names),uncompressedBytes=sum(entry.file_size for entry in jar.infolist()))


def validate_repository(repository,manifest):
    require(type(manifest) is dict and type(manifest.get('schemaVersion')) is int and manifest['schemaVersion']==1,'Missing supported preview schema')
    source=manifest.get('sourceCommit');require(type(source) is str and re.fullmatch('[a-f0-9]{40}',source),'Invalid immutable source commit')
    version=manifest.get('version');expected={row['path']:row['coordinates'] for row in expected_artifacts(version)}
    rows=manifest.get('artifacts');require(type(rows) is list and len(rows)==33,'Exactly 33 deliverable files are required')
    require(all(type(row) is dict and type(row.get('path')) is str for row in rows),'Malformed artifact row')
    require({row['path'] for row in rows}==set(expected),'Missing, duplicated or unexpected artifact inventory')
    require(repository.is_dir() and not repository.is_symlink(),'Invalid preview repository')
    own_files={path.relative_to(repository).as_posix() for path in (repository/'io/curiousfixes').rglob('*') if path.is_file() and path.suffix in ('.jar','.pom')}
    require(own_files==set(expected),'Unexpected own artifacts or snapshot fallback in consumer repository')
    for row in rows:
        require(row.get('coordinates')==expected[row['path']] and row.get('sourceCommit')==source,'Artifact coordinate/source mismatch')
        path=repository/row['path']
        require(path.resolve().is_relative_to(repository.resolve()) and path.is_file() and not path.is_symlink(),'Missing or unsafe candidate artifact')
        for parent in path.parents:
            if parent==repository.parent:break
            require(not parent.is_symlink() and not (hasattr(parent,'is_junction') and parent.is_junction()),'Reparse artifact path rejected')
        require(type(row.get('bytes')) is int and 0<row['bytes']<=67108864,'Invalid artifact size')
        require(type(row.get('sha256')) is str and re.fullmatch('[a-f0-9]{64}',row['sha256']),'Invalid artifact hash')
        require(path.stat().st_size==row['bytes'] and digest(path)==row['sha256'],'Candidate artifact bytes changed')
        c=row['coordinates']
        if c['type']=='pom':
            raw=path.read_bytes();require(b'<!DOCTYPE' not in raw.upper() and b'<!ENTITY' not in raw.upper(),'Unsafe POM XML')
            require(b'0.1.0-SNAPSHOT' not in raw,'Own snapshot coordinate remains')
            tree=ET.fromstring(raw);require(tree.tag=='{'+NS['m']+'}project','Invalid Maven POM')
            group=tree.findtext('m:groupId',namespaces=NS) or tree.findtext('m:parent/m:groupId',namespaces=NS)
            actual_version=tree.findtext('m:version',namespaces=NS) or tree.findtext('m:parent/m:version',namespaces=NS)
            require(group==c['groupId'] and tree.findtext('m:artifactId',namespaces=NS)==c['artifactId'] and actual_version==version,'POM coordinates disagree')
            parent=tree.find('m:parent',NS)
            if parent is not None:
                require(parent.findtext('m:groupId',namespaces=NS)=='io.curiousfixes' and parent.findtext('m:artifactId',namespaces=NS)=='testbranch-parent' and parent.findtext('m:version',namespaces=NS)==version,'Parent resolution can select another candidate')
            for dependency in tree.findall('.//m:dependency',NS):
                if dependency.findtext('m:groupId',namespaces=NS)!='io.curiousfixes':continue
                require(dependency.findtext('m:artifactId',namespaces=NS) in ('testbranch-parent',)+tuple('testbranch-'+name for name in API),'Unexpected own dependency')
                require(dependency.findtext('m:version',namespaces=NS) in (version,'${project.version}'),'Own dependency uses another version')
                require(not dependency.findtext('m:classifier',namespaces=NS),'Own dependency unexpectedly selects a classifier')
        else:
            actual=archive_contents(path,c['artifactId'],c['classifier'],version)
            require(row.get('archive')==actual,'Expected archive content inventory differs')
    return dict(artifactFiles=33,binaryJars=8,sourceJars=8,javadocJars=8,poms=9,sourceCommit=source,version=version,
                verificationScope='Artifact repository only; consumer and release completion are not inferred')


def main():
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('--repository',type=Path,required=True);parser.add_argument('--manifest',type=Path,required=True)
    args=parser.parse_args();print(json.dumps(validate_repository(args.repository,read_manifest(args.manifest)),sort_keys=True));return 0


if __name__=='__main__':raise SystemExit(main())
