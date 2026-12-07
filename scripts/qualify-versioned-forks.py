"""Prepare unpublished audit coordinates and qualify real Spring forks with exact ownership witnesses.
Synthetic contract tests for this tool are not Java execution evidence. No infrastructure deletion is performed.
"""
import argparse
import importlib.util
import datetime as dt
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import threading
import time
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parents[1]
LIBRARIES = ("core", "postgres", "junit5", "spring-boot", "redis", "kafka", "coordinator", "maven-extension")


def require(condition, message="Qualification contract failed"):
    if not condition:
        raise ValueError(message)


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def missing_owned_resource(stderr, kind, identity):
    """Only an exact daemon not-found response proves absence; connection errors never do."""
    if type(stderr) is not str or type(identity) is not str or re.fullmatch('[a-f0-9]{64}',identity) is None:
        return False
    prefix=r'(?:Error response from daemon: |Error: )?'
    quoted=re.escape(identity)
    if kind=='container':pattern=prefix+r'No such (?:container|object):\s*'+quoted
    elif kind=='volume':pattern=prefix+r'(?:get '+quoted+r': no such volume|No such volume:\s*'+quoted+r')'
    else:return False
    return re.fullmatch(pattern,stderr.strip(),re.IGNORECASE) is not None


def private_directory(path):
    require(not path.exists(), "Preserve the earlier attempt and choose a new destination")
    for ancestor in (path, *path.parents):
        require(not ancestor.is_symlink() and not (hasattr(ancestor, "is_junction") and ancestor.is_junction()), "Reparse path rejected")
    path.mkdir(parents=True)
    if os.name == "nt":
        identity = subprocess.check_output(["whoami"], text=True).strip()
        subprocess.run(["icacls", str(path), "/inheritance:r", "/grant:r", identity + ":(OI)(CI)F"], check=True, capture_output=True)
    else:
        path.chmod(0o700)
    return path


def artifact_paths(version):
    require(re.fullmatch(r"0\.1\.0-(?:audit\.[a-f0-9]{12}|preview\.[1-9][0-9]{0,5})", version) is not None)
    result = []
    for name in ("testbranch-parent",) + tuple("testbranch-" + value for value in LIBRARIES):
        suffixes = (".pom",) if name == "testbranch-parent" else (".pom", ".jar", "-sources.jar", "-javadoc.jar")
        result.extend(f"io/curiousfixes/{name}/{version}/{name}-{version}{suffix}" for suffix in suffixes)
    return result


def verify_inventory(repository, manifest):
    require(type(manifest) is dict and type(manifest.get("sourceCommit")) is str)
    require(re.fullmatch(r"[a-f0-9]{40}", manifest["sourceCommit"]) is not None)
    if manifest["version"].startswith("0.1.0-audit."):
        require(manifest["version"] == "0.1.0-audit." + manifest["sourceCommit"][:12])
    else:
        require(re.fullmatch(r"0\.1\.0-preview\.[1-9][0-9]{0,5}",manifest["version"]) is not None)
    rows = manifest["artifacts"]
    require(type(rows) is list and len(rows) == 33)
    require({row["path"] for row in rows} == set(artifact_paths(manifest["version"])))
    api = {"core": "core/WorkerEnvironment", "postgres": "postgres/PostgreSqlTestBranch",
           "junit5": "junit5/TestBranchEnvironment", "spring-boot": "spring/boot/TestBranchSpringEnvironment",
           "redis": "redis/RedisTestBranch", "kafka": "kafka/KafkaTestBranch",
           "coordinator": "coordinator/PostgreSqlCoordinator", "maven-extension": "maven/TestBranchLifecycleParticipant"}
    ns = {"m": "http://maven.apache.org/POM/4.0.0"}
    for row in rows:
        path = repository / row["path"]
        require(path.resolve().is_relative_to(repository.resolve()) and not path.is_symlink())
        require(type(row["bytes"]) is int and row["bytes"] > 0)
        require(type(row["sha256"]) is str and re.fullmatch("[a-f0-9]{64}", row["sha256"]) is not None)
        require(path.stat().st_size == row["bytes"] and digest(path) == row["sha256"], "Candidate artifact changed")
        name = path.parent.parent.name
        if path.suffix == ".pom":
            require(b"0.1.0-SNAPSHOT" not in path.read_bytes(), "Snapshot candidate dependency")
            tree = ET.parse(path).getroot()
            require(tree.tag == "{" + ns["m"] + "}project")
            group = tree.findtext("m:groupId", namespaces=ns) or tree.findtext("m:parent/m:groupId", namespaces=ns)
            version = tree.findtext("m:version", namespaces=ns) or tree.findtext("m:parent/m:version", namespaces=ns)
            require(group == "io.curiousfixes" and version == manifest["version"])
            require(tree.findtext("m:artifactId", namespaces=ns) == name)
            for dependency in tree.findall(".//m:dependency", ns):
                if dependency.findtext("m:groupId", namespaces=ns) == "io.curiousfixes":
                    require(dependency.findtext("m:version", namespaces=ns) in (manifest["version"], "${project.version}"))
                    require(dependency.findtext("m:artifactId", namespaces=ns) in {"testbranch-parent", *("testbranch-" + value for value in LIBRARIES)})
                    require(not dependency.findtext("m:classifier", namespaces=ns))
        if path.suffix == ".jar":
            with zipfile.ZipFile(path) as jar:
                names = jar.namelist()
                require(len(names) <= 10000 and sum(i.file_size for i in jar.infolist()) <= 67108864)
                symbol = "io/curiousfixes/testbranch/" + api[name.removeprefix("testbranch-")]
                if path.name.endswith("-sources.jar"):
                    require(symbol + ".java" in names, "Expected API source missing")
                elif path.name.endswith("-javadoc.jar"):
                    require("index.html" in names and symbol + ".html" in names, "Expected API Javadoc missing")
                else:
                    require(symbol + ".class" in names, "Expected API bytecode missing")
                    require(jar.read(symbol + ".class").startswith(bytes.fromhex("cafebabe")), "Invalid class header")


def parameterize_consumer(source, destination):
    shutil.copytree(source, destination)
    pom = destination / "pom.xml"
    original = pom.read_bytes()
    text = original.decode("utf-8")
    require(text.count("<forkCount>2</forkCount>") == 2 and text.count("<fixture.forks>2</fixture.forks>") == 2)
    text = text.replace("<forkCount>2</forkCount>", "<forkCount>${fixture.forks}</forkCount>")
    text = text.replace("<fixture.forks>2</fixture.forks>", "<fixture.forks>${fixture.forks}</fixture.forks>")
    require(text.count("<argLine>-Xmx384m</argLine>") == 2)
    text = text.replace("<argLine>-Xmx384m</argLine>", "<argLine>${fixture.jvmArgs}</argLine>")
    text = text.replace("<properties>", "<properties><fixture.forks>2</fixture.forks><fixture.jvmArgs>-Xmx384m</fixture.jvmArgs>", 1)
    pom.write_text(text, encoding="utf-8")
    ns = {"m": "http://maven.apache.org/POM/4.0.0"}
    tree = ET.parse(pom).getroot()
    require(tree.findtext("m:properties/m:fixture.forks", namespaces=ns) == "2")
    require(tree.findtext("m:properties/m:fixture.jvmArgs", namespaces=ns) == "-Xmx384m")
    selected = [node for node in tree.findall("m:build/m:plugins/m:plugin", ns)
                if node.findtext("m:artifactId", namespaces=ns) in ("maven-surefire-plugin", "maven-failsafe-plugin")]
    require(len(selected) == 2)
    for node in selected:
        require(node.findtext("m:configuration/m:forkCount", namespaces=ns) == "${fixture.forks}")
        require(node.findtext("m:configuration/m:argLine", namespaces=ns) == "${fixture.jvmArgs}")
        require(node.findtext("m:configuration/m:systemPropertyVariables/m:fixture.forks", namespaces=ns) == "${fixture.forks}")
    for path in (destination / "src").rglob("*"):
        if path.is_file():
            require(path.read_bytes() == (source / path.relative_to(destination)).read_bytes(), "Business source changed")
    return {"beforeSha256": hashlib.sha256(original).hexdigest(), "afterSha256": digest(pom),
            "semanticValidation": "Both fork/plugin system properties use fixture.forks, default2; business sources unchanged"}


def prepare(args):
    base = args.destination.resolve()
    require(base.is_relative_to(ROOT.resolve() / '.audit'), "Generated experiments must stay in ignored .audit")
    require(re.fullmatch("HEAD|[a-f0-9]{40}", args.source) is not None)
    source = subprocess.check_output(["git", "rev-parse", "--verify", args.source + "^{commit}"], cwd=ROOT, text=True).strip()
    private_directory(base)
    manifest = {"sourceCommit": source, "version": "0.1.0-audit." + source[:12], "purpose": "Versioned fork qualification; not final preview",
                "completed": False, "published": False, "preparationToolSha256": digest(Path(__file__)), "transforms": [], "artifacts": []}
    (base / "experiment.json").write_text(json.dumps(manifest, indent=2) + "\n")
    archive = base / "source.zip"
    subprocess.run(["git", "archive", "--format=zip", "--output=" + str(archive), source], cwd=ROOT, check=True)
    manifest["sourceZipSha256"] = digest(archive)
    stage = base / "source"; stage.mkdir()
    with zipfile.ZipFile(archive) as package:
        for item in package.infolist(): require((stage / item.filename).resolve().is_relative_to(stage))
        package.extractall(stage)
    for path in stage.rglob("*.xml"):
        if path.name not in ("pom.xml", "extensions.xml"): continue
        original = path.read_bytes(); changed = original.replace(b"0.1.0-SNAPSHOT", manifest["version"].encode())
        if original != changed:
            path.write_bytes(changed)
            manifest["transforms"].append({"path": path.relative_to(stage).as_posix(), "beforeSha256": hashlib.sha256(original).hexdigest(), "afterSha256": digest(path)})
    require(bool(manifest["transforms"]))
    settings = ET.Element("settings"); profile = ET.SubElement(ET.SubElement(settings, "profiles"), "profile")
    ET.SubElement(profile, "id").text = "read-only-third-party-cache"
    for plural, singular in (("repositories", "repository"), ("pluginRepositories", "pluginRepository")):
        repo = ET.SubElement(ET.SubElement(profile, plural), singular)
        ET.SubElement(repo, "id").text = "read-only-third-party-cache"
        ET.SubElement(repo, "url").text = args.dependency_cache.resolve().as_uri()
        ET.SubElement(ET.SubElement(repo, "snapshots"), "enabled").text = "false"
    ET.SubElement(ET.SubElement(settings, "activeProfiles"), "activeProfile").text = "read-only-third-party-cache"
    ET.ElementTree(settings).write(base / "settings.xml", encoding="utf-8", xml_declaration=True)
    maven = shutil.which("mvn"); require(maven is not None)
    env = os.environ | {"MAVEN_OPTS": "-Xmx512m -XX:ActiveProcessorCount=2"}
    command = [maven, "-B", "-ntp", "--settings", str(base / "settings.xml"), "-Dmaven.repo.local=" + str(base / "build-repository"),
               "-Partifacts,!central-release", "-Dtestbranch.central.skipUpload=true", "-Dgpg.skip=true", "-DskipTests", "-Dinvoker.skip=true", "install"]
    with (base / "artifact-build.log").open("wb") as log:
        process = subprocess.Popen(command, cwd=stage, env=env, stdout=log, stderr=subprocess.STDOUT)
        manifest.update(artifactBuildLauncherPid=process.pid, artifactBuildLaunchedAt=dt.datetime.now(dt.timezone.utc).isoformat())
        (base / "experiment.json").write_text(json.dumps(manifest, indent=2) + "\n")
        try:
            code = process.wait(timeout=1800)
        except subprocess.TimeoutExpired:
            manifest.update(status="PENDING_BUILD_PROCESS", launcherStillAlive=process.poll() is None)
            (base / "experiment.json").write_text(json.dumps(manifest, indent=2) + "\n")
            return 1
    require(code == 0, "Artifact build failed; retain its raw log")
    repository = base / "consumer-repository"
    for relative in artifact_paths(manifest["version"]):
        original = base / "build-repository" / relative; copied = repository / relative
        copied.parent.mkdir(parents=True, exist_ok=True); shutil.copyfile(original, copied)
        manifest["artifacts"].append({"path": relative, "bytes": copied.stat().st_size, "sha256": digest(copied)})
    verify_inventory(repository, manifest)
    manifest["consumerPomTransform"] = parameterize_consumer(stage / "examples/full-stack-spring", base / "consumer-validated")
    # Consumer resolution cannot recover a missing TestBranch file from the build repository.
    cache = base / "third-party-cache"
    for path in (base / "build-repository").rglob("*"):
        if not path.is_file(): continue
        relative = path.relative_to(base / "build-repository")
        if relative.as_posix().startswith("io/curiousfixes/"): continue
        require(not path.is_symlink())
        target = cache / relative
        target.parent.mkdir(parents=True, exist_ok=True)
        try: os.link(path, target)
        except OSError: shutil.copyfile(path, target)
    require(cache.is_dir())
    for node in settings.findall(".//url"): node.text = cache.as_uri()
    ET.ElementTree(settings).write(base / "consumer-settings.xml", encoding="utf-8", xml_declaration=True)
    manifest["consumerDependencyCache"] = "Build dependencies only; all io/curiousfixes paths excluded"
    manifest["artifactAssemblyVerified"] = True
    (base / "experiment.json").write_text(json.dumps(manifest, indent=2) + "\n")
    (base / "validated-setup.json").write_text(json.dumps({"valid": True, "artifacts": 33, "version": manifest["version"], "businessSourcesUnchanged": True}) + "\n")
    print("Prepared 33 unpublished audit artifacts; no tests or release completion claimed.")
    return 0


def host_free_bytes():
    if os.name == "nt":
        return int(subprocess.check_output(["powershell", "-NoProfile", "-Command", "(Get-CimInstance Win32_OperatingSystem).FreePhysicalMemory"], text=True, timeout=20).strip()) * 1024
    values = dict(line.split(":", 1) for line in Path("/proc/meminfo").read_text().splitlines())
    return int(values["MemAvailable"].split()[0]) * 1024


def verify_phase_rows(rows, worker_classes):
    # Each worker class acquires once in each phase. ExecutableJarIT acquires one additional lease.
    expected = 2 * worker_classes + 1
    clients = [row['traceId'] for row in rows if row['phase'] == 'CLIENT_ACQUIRE']
    servers = [row['traceId'] for row in rows if row['phase'] == 'SERVER_ACQUIRE']
    require(len(clients) == len(set(clients)) == len(servers) == len(set(servers)) == expected,
            'Executed acquisition count does not match workers plus executable application')
    require(set(clients) == set(servers), 'Client/server phase correlations differ')
    per_acquisition = {'SERVER_QUEUE_ARRIVAL', 'SERVER_QUEUE', 'SERVER_POSTGRES', 'SERVER_KAFKA', 'SERVER_REDIS', 'SERVER_MANIFEST', 'SERVER_RESPONSE'}
    for trace in clients:
        selected = [row for row in rows if row['traceId'] == trace]
        for phase in per_acquisition:
            require(sum(row['phase'] == phase for row in selected) == 1, 'Missing or duplicated acquisition subphase')
    phases = {row['phase'] for row in rows}
    require({'POSTGRES_SOCKET_CONNECT', 'POSTGRES_INCARNATION_INSPECT', 'POSTGRES_JDBC_CONNECT', 'POSTGRES_SERVER_IDENTITY', 'POSTGRES_DATABASE_CLONE', 'POSTGRES_HIKARI_INIT'} <= phases,
            'PostgreSQL phase coverage missing')
    require(all(row['outcome'] == 'completed' for row in rows), 'Incomplete or failed phase retained; inspect the attempt')
    return expected

def run(args):
    base=args.experiment.resolve()
    require(base.is_relative_to((ROOT/'.audit').resolve()))
    require(1<=args.attempt<=100)
    output = base / f'probe-forks{args.forks}-attempt{args.attempt}'
    private_directory(output)
    manifest = json.loads((base / 'experiment.json').read_text())
    require(json.loads((base / 'validated-setup.json').read_text())['valid'] is True)
    verify_inventory(base / 'consumer-repository', manifest)
    require(manifest.get('preparationToolSha256') == digest(Path(__file__)), 'Preparation tool changed')
    require((base / 'consumer-settings.xml').is_file(), 'Missing restricted consumer settings')
    free = host_free_bytes()
    profiling_reserve = 64 * (1 + args.forks) if getattr(args, 'record_phases', False) else 0
    required = (1280 + 384 * args.forks + profiling_reserve) * 1024 * 1024
    state = {'sourceCommit': manifest['sourceCommit'], 'version': manifest['version'], 'forks': args.forks, 'attempt': args.attempt, 'classification': 'EXPERIMENTAL functional probe; not performance evidence', 'hostFreeBytes': free, 'requiredHostBytes': required, 'status': 'PREPARING', 'completed': False, 'startedAt': dt.datetime.now(dt.timezone.utc).isoformat()}

    def save():
        (output / 'result.json').write_text(json.dumps(state, indent=2) + '\n')
    save()
    if free < required:
        state.update(status='BLOCKED_HEADROOM')
        save()
        raise SystemExit(2)
    repo = output / 'repository'
    repo.mkdir()
    for row in manifest['artifacts']:
        source = base / 'consumer-repository' / row['path']
        require(hashlib.sha256(source.read_bytes()).hexdigest() == row['sha256'])
        target = repo / row['path']
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(source, target)
    project = output / 'project'
    shutil.copytree(base / 'consumer-validated', project)
    require(hashlib.sha256((project / 'pom.xml').read_bytes()).hexdigest() == manifest['consumerPomTransform']['afterSha256'])
    for f in (project / 'src').rglob('*'):
        if f.is_file():
            require(f.read_bytes() == (base / 'source/examples/full-stack-spring' / f.relative_to(project)).read_bytes())
    worker_names = ['One', 'Two', 'Three', 'Four']
    generated = []
    if args.forks == 8:
        worker_names += ['Five', 'Six', 'Seven', 'Eight']
        for name in worker_names[4:]:
            for suffix in ('Test', 'IT'):
                template_file = project / 'src/test/java/fixture' / ('One' + suffix + '.java')
                template_text = template_file.read_text()
                old = 'class One' + suffix
                require(template_text.count(old) == 1)
                generated_file = template_file.with_name(name + suffix + '.java')
                generated_file.write_text(template_text.replace(old, 'class ' + name + suffix, 1))
                generated.append({'path': generated_file.relative_to(project).as_posix(), 'sha256': digest(generated_file)})
    state.update(logicalWorkersPerPhase=len(worker_names), generatedWorkerSources=generated)
    save()
    env = os.environ | {'TESTCONTAINERS_RYUK_DISABLED': 'true', 'MAVEN_OPTS': '-Xmx512m -XX:ActiveProcessorCount=2'}
    if os.name == 'nt':
        env['DOCKER_HOST'] = 'npipe:////./pipe/docker_engine_linux'

    def docker(*words, missing=False):
        r = subprocess.run(['docker', *words], env=env, capture_output=True, text=True, timeout=15)
        kind='volume' if words[:2]==('volume','inspect') else 'container'
        if missing and r.returncode and missing_owned_resource(r.stderr,kind,words[-1]):
            return None
        if r.returncode:
            raise RuntimeError('Docker ' + words[0] + ' failed')
        return r.stdout.strip()
    daemon = json.loads(docker('info', '--format', '{{json .}}'))
    state.update(daemonId=daemon['ID'], daemonMemoryBytes=daemon['MemTotal'], daemonCpuCount=daemon['NCPU'])
    if daemon['MemTotal'] < (1024 + 64 * args.forks) * 1024 * 1024:
        state.update(status='BLOCKED_ENGINE_HEADROOM')
        save()
        return 2
    events = []
    snapshots = {}
    errors = []
    lock = threading.Lock()
    template = '{"id":{{json .Id}},"imageId":{{json .Image}},"created":{{json .Created}},"state":{{json .State.Status}},"startedAt":{{json .State.StartedAt}},"ports":{{json .NetworkSettings.Ports}},"session":{{json (index .Config.Labels "org.testcontainers.sessionId")}},"mounts":{{json .Mounts}}}'
    until = (dt.datetime.now(dt.timezone.utc) + dt.timedelta(minutes=20)).isoformat()
    error_stream = (output / 'events-stderr.log').open('w')
    watch = subprocess.Popen(['docker', 'events', '--since', state['startedAt'], '--until', until, '--filter', 'type=container', '--filter', 'label=org.testcontainers=true', '--format', '{{json .}}'], env=env, stdout=subprocess.PIPE, stderr=error_stream, text=True)

    def observe():
        try:
            while True:
                line = watch.stdout.readline(131073)
                if not line: break
                require(len(line) <= 131072, 'Oversized Docker event')
                event = json.loads(line)
                cid = event.get('Actor', {}).get('ID')
                action = event.get('Action')
                if not re.fullmatch('[a-f0-9]{64}', cid or ''):
                    raise RuntimeError('Noncanonical event identity')
                if action not in ['create', 'start', 'die', 'stop', 'destroy']:
                    continue
                with lock:
                    if len(events) >= 512:
                        raise RuntimeError('Event guard exceeded')
                    events.append({'containerId': cid, 'action': action, 'timeNano': event.get('timeNano')})
                if action not in ['create', 'start']:
                    continue
                text = docker('inspect', '--format', template, cid, missing=True)
                if text is None:
                    continue
                info = json.loads(text)
                require(info['id'] == cid and re.fullmatch('sha256:[a-f0-9]{64}', info['imageId']))
                selected = []
                for mount in info['mounts']:
                    if mount.get('Type') == 'volume' and mount.get('Name'):
                        volume = json.loads(docker('volume', 'inspect', mount['Name']))[0]
                        selected.append({k: volume.get(k) for k in ['Name', 'Driver', 'CreatedAt', 'Mountpoint']})
                info['mounts'] = selected
                with lock:
                    require(len(snapshots) < 64 or cid in snapshots, 'Snapshot guard exceeded')
                    snapshots[cid] = info
                    (output / 'pre-teardown-snapshots.json').write_text(json.dumps(snapshots, indent=2) + '\n')
        except BaseException as failure:
            with lock:
                errors.append(type(failure).__name__)
    thread = threading.Thread(target=observe, name='owned-container-events', daemon=True)
    thread.start()
    command = [shutil.which('mvn'), '-B', '-ntp', '--settings', str(base / 'consumer-settings.xml'), '-Dmaven.repo.local=' + str(repo), '-Dapi.version=1.44', '-Dfixture.forks=' + str(args.forks), 'clean', 'verify']
    if getattr(args, 'record_phases', False):
        # VM startup, before provider lifecycle locks: recording never initializes an output directory under a lifecycle lock.
        import sys
        subprocess.run([sys.executable, '-I', str(ROOT / 'scripts/create-safe-jfr.py'), str(output / 'phase-profile.jfc'), '--phases-only'], check=True)
        (output / 'phase-recordings/forks').mkdir(parents=True)
        jfr_log = ' -Xlog:jfr+startup=info:file=../phase-recordings/jfr-startup-%p.log'
        env['MAVEN_OPTS'] += ' -XX:StartFlightRecording=settings=../phase-profile.jfc,filename=../phase-recordings/owner.jfr,dumponexit=true,maxsize=16m' + jfr_log
        command.insert(-2, '-Dfixture.jvmArgs=-Xmx384m -XX:StartFlightRecording=settings=../phase-profile.jfc,filename=../phase-recordings/forks/,dumponexit=true,maxsize=16m' + jfr_log)
        state.update(phaseProfiling=True, timingComparisonsAllowed=False)
    state.update(status='RUNNING', command=command)
    save()
    started = time.monotonic()
    try:
        with (output / 'maven.log').open('wb') as log:
            process = subprocess.Popen(command, cwd=project, env=env, stdout=log, stderr=subprocess.STDOUT)
            state.update(launcherPid=process.pid, launchedAt=dt.datetime.now(dt.timezone.utc).isoformat())
            save()
            try:
                code = process.wait(timeout=1200)
                state.update(mavenExitCode=code, observedWallSeconds=time.monotonic() - started)
            except subprocess.TimeoutExpired:
                # Do not kill only a shell parent and silently orphan its Java children.
                # This attempt is incomplete and retains launch/ownership witnesses for explicit recovery.
                state.update(status='PENDING_PROCESS', launcherStillAlive=process.poll() is None,
                             observedWallSeconds=time.monotonic() - started)
                save()
    finally:
        watch.terminate()
        thread.join(timeout=20)
        if thread.is_alive():
            errors.append('ObserverThreadDidNotStop')
        if watch.stdout:
            watch.stdout.close()
        watch.wait(timeout=20)
        error_stream.close()
        with lock:
            (output / 'container-observation.json').write_text(json.dumps({'events': events, 'snapshots': snapshots, 'errors': errors}, indent=2) + '\n')
        state.update(observerStopped=not thread.is_alive(), observerErrors=errors)
        save()

    if state['status'] == 'PENDING_PROCESS':
        return 1

    def props(path):
        result = {}
        for line in path.read_text().splitlines():
            if '=' in line and (not line.startswith(('#', '!'))):
                key, value = line.split('=', 1)
                value = re.sub('\\\\u([0-9a-fA-F]{4})', lambda m: chr(int(m[1], 16)), value)
                value = re.sub('\\\\(.)', lambda m: {'t': '\t', 'n': '\n', 'r': '\r', 'f': '\x0c'}.get(m[1], m[1]), value)
                result[key] = value
        return result
    try:
        require(state['mavenExitCode'] == 0 and (not errors) and state['observerStopped'])
        totals = dict(tests=0, failures=0, errors=0, skipped=0)
        workers = []
        for phase in ['surefire', 'failsafe']:
            reports = list((project / 'target' / (phase + '-reports')).glob('TEST-*.xml'))
            require(len(reports) == len(worker_names) + (1 if phase == 'failsafe' else 0))
            suffix = 'Test' if phase == 'surefire' else 'IT'
            expected_suites = {'fixture.' + name + suffix for name in worker_names}
            if phase == 'failsafe': expected_suites.add('fixture.ExecutableJarIT')
            actual_suites = set()
            for report in reports:
                spec = importlib.util.spec_from_file_location('root_report_contract', ROOT / 'scripts/summarize-test-reports.py')
                checker = importlib.util.module_from_spec(spec); spec.loader.exec_module(checker)
                suite, counts = checker.validated_suite(report)
                actual_suites.add(suite.get('name'))
                for key in totals:
                    totals[key] += counts[key]
            require(actual_suites == expected_suites)
            rows = [props(p) for p in (project / 'target/evidence' / phase).glob('*.properties')]
            require(len(rows) == len(worker_names))
            require(len({r['pid'] for r in rows}) == args.forks)
            workers += rows
        require(totals == dict(tests=2 * len(worker_names) + 1, failures=0, errors=0, skipped=0))
        for key in ['database', 'topic', 'group', 'redisContainerId', 'redisRunId']:
            require(len({r[key] for r in workers}) == 2 * len(worker_names))
        for key in ['server', 'broker']:
            require(len({r[key] for r in workers}) == 1)
        summaries = list((project / 'target/testbranch-results').glob('*.properties'))
        require(len(summaries) == 1)
        summary = props(summaries[0])
        require(summary['cleanup'] == 'verified')
        require(all(row['pid'] != summary['ownerPid'] for row in workers))
        owner = json.loads((Path(summary['manifestDirectory']) / 'owner.json').read_text())
        seeds = [v for k, v in owner.items() if k.endswith('ContainerId')]
        require(len(seeds) == 2 and all((cid in snapshots for cid in seeds)))
        sessions = {snapshots[cid]['session'] for cid in seeds}
        require(len(sessions) == 1 and all(type(session) is str and re.fullmatch('[a-f0-9-]{36}', session) for session in sessions))
        owned = {cid: v for cid, v in snapshots.items() if v['session'] in sessions}
        require({r['redisContainerId'] for r in workers} <= owned.keys())
        for cid, info in owned.items():
            require(docker('container','inspect', cid, missing=True) is None)
            for mount in info['mounts']:
                require(docker('volume', 'inspect', mount['Name'], missing=True) is None)
        require(docker('info', '--format', '{{.ID}}') == state['daemonId'])
        verify_inventory(repo, manifest)
        state.update(junit=totals, actualForksPerPhase=args.forks, evidencedWorkers=len(workers), ownedContainerIds=list(owned), ownedAnonymousVolumes=[m for v in owned.values() for m in v['mounts']], exactContainersAbsent=True, exactVolumesAbsent=True, artifactsUnchanged=True)
        save()
        if state.get('phaseProfiling'):
            state.update(validationStage='typed_phase_export'); save()
            recordings = sorted((output / 'phase-recordings').rglob('*.jfr'))
            require(len(recordings) == 1 + 2 * args.forks, 'Missing owner/fork phase recordings')
            phase_rows = []
            for recording in recordings:
                exported = recording.with_suffix('.json')
                subprocess.run(['java', str(ROOT / 'scripts/ExportPhaseRecording.java'), str(recording), str(exported)], check=True, timeout=45)
                value = json.loads(exported.read_text())
                require(value['eventCount'] == len(value['events']) and value['recordingSha256'] == digest(recording))
                phase_rows += value['events']
            acquisitions = verify_phase_rows(phase_rows, len(worker_names))
            state.update(typedPhaseEventCount=len(phase_rows), acquisitionTraceCount=acquisitions, phaseRecordingSha256=[digest(path) for path in recordings])
        state.update(status='PASSED', completed=True, validationStage='complete')
    except BaseException as failure:
        state.update(status='FAILED', validationFailureType=type(failure).__name__)
        save()
        raise
    save()
    print(json.dumps({k: state[k] for k in ['status', 'version', 'actualForksPerPhase', 'junit', 'exactContainersAbsent', 'exactVolumesAbsent']}))
    return 0


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    preparation = commands.add_parser("prepare")
    preparation.add_argument("--source", default="HEAD")
    preparation.add_argument("--destination", type=Path, required=True)
    preparation.add_argument("--dependency-cache", type=Path, default=Path.home() / ".m2/repository")
    execution = commands.add_parser("run")
    execution.add_argument("--experiment", type=Path, required=True)
    execution.add_argument("--forks", type=int, choices=(1, 2, 4, 8), required=True)
    execution.add_argument("--attempt", type=int, required=True)
    execution.add_argument("--record-phases", action="store_true", help="Separate intrusive JFR phase experiment, never a timing comparison")
    args = parser.parse_args()
    return prepare(args) if args.command == "prepare" else run(args)


if __name__ == "__main__":
    raise SystemExit(main())
