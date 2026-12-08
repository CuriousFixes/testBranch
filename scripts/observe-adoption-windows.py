"""Observe a pinned external test run. The legacy filename supports Windows and Linux."""
import argparse
import datetime as dt
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import threading
import time
import uuid


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def select_business_arguments(arguments, methods):
    selected=list(arguments)
    positions=[index for index,value in enumerate(selected) if value.startswith("-Dtest=")]
    require(len(positions)==1,"Require exactly one existing test selector")
    selected[positions[0]]="-Dtest=PostgresIntegrationTests#"+"+".join(methods)
    return selected


parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("application", choices=("petclinic", "jhipster", "kafka-microservices"))
parser.add_argument("mode", choices=("original", "adapted"))
parser.add_argument("checkout", type=Path)
parser.add_argument("output", type=Path)
parser.add_argument("--library-artifact-evidence", type=Path,
                    help="Source/build inventory whose binary hashes must match the installed Maven artifacts")
parser.add_argument("--maven-repository", type=Path, default=Path.home()/".m2/repository")
parser.add_argument("--image-evidence", type=Path,
                    help="Runtime image identity reference with windowsImages; this does not imply a vulnerability scan")
parser.add_argument("--library-version", default="0.1.0-SNAPSHOT")
parser.add_argument("--maven-settings", type=Path)
parser.add_argument("--timing-only", action="store_true", help="Linux: retain minimal ownership observations without process/container resource profiling")
parser.add_argument("--clean", action="store_true", help="Clean application outputs before every selected execution")
parser.add_argument("--business-methods", help="Petclinic: exactly two original method names, comma-separated; excludes the added peer check only for equivalent-work timing")
parser.add_argument("--original-postgres-image", help="Petclinic original only: exact image ID matching the supplied runtime inventory")
args = parser.parse_args()
require(os.name == "nt" or sys.platform.startswith('linux'), "Qualification process counters require Windows or Linux")
require(not args.timing_only or sys.platform.startswith('linux'), "Timing-only PID ownership binding is currently qualified on Linux")
if args.business_methods:
    methods=args.business_methods.split(',')
    require(args.application=='petclinic' and len(methods)==2 and len(set(methods))==2 and all(re.fullmatch('[A-Za-z_][A-Za-z0-9_]{0,100}',name) for name in methods), 'Require two explicit original Petclinic methods')
if args.original_postgres_image:
    require(args.application=='petclinic' and args.mode=='original' and args.image_evidence is not None and re.fullmatch('sha256:[a-f0-9]{64}',args.original_postgres_image), 'Original override requires exact image provenance')
root = Path(__file__).resolve().parents[1]
def module(name):
    spec = importlib.util.spec_from_file_location(name.replace('-', '_'), root / 'scripts' / name)
    value = importlib.util.module_from_spec(spec); spec.loader.exec_module(value); return value
contracts = module('verify-preview-artifacts.py')
reports = module('summarize-test-reports.py')
forks = module('qualify-versioned-forks.py')
observer_sha = hashlib.sha256(Path(__file__).read_bytes()).hexdigest()
checkout = args.checkout.resolve()
output = args.output.resolve()
forks.private_directory(output)
metadata = next(a for a in json.loads((root / "docs/evidence/advanced/adoption-patches.json").read_text())
                if a["application"] == args.application)
revision = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=checkout, text=True).strip()
require(revision == metadata["upstream_commit"], "Checkout must match the pinned upstream revision")
if args.mode == "original":
    require(not subprocess.check_output(["git", "status", "--porcelain"], cwd=checkout, text=True).strip(), "Original checkout must be clean")
else:
    patch = root/metadata["patch"]
    require(hashlib.sha256(patch.read_bytes()).hexdigest() == metadata["patch_sha256"], "Patch inventory hash mismatch")
    require(args.library_artifact_evidence is not None and args.image_evidence is not None, "Adapted runs require exact artifact and runtime-image inventories")
    require(re.fullmatch(r"0\.1\.0-preview\.[1-9][0-9]{0,5}", args.library_version) is not None, "Final adoption requires explicit versioned preview artifacts")
    versioned_patch = output / 'versioned-adapter.patch'
    versioned_patch.write_bytes(patch.read_bytes().replace(b'0.1.0-SNAPSHOT', args.library_version.encode('ascii')))
    expected_index = os.environ | {"GIT_INDEX_FILE":str(output/"expected-patch.index")}
    for words in (["read-tree", "HEAD"], ["apply", "--cached", str(versioned_patch)], ["diff", "--quiet", "--no-ext-diff"]):
        subprocess.run(["git", *words], cwd=checkout, env=expected_index, check=True, capture_output=True)
    require(not subprocess.check_output(["git", "ls-files", "--others", "--exclude-standard"], cwd=checkout, env=expected_index, text=True).strip(),
            "Adapted checkout contains unexpected untracked files")
repository = args.maven_repository.resolve()
library_commit = None
library_artifacts = {}
if args.mode == "adapted" and args.library_artifact_evidence:
    inventory = contracts.read_manifest(args.library_artifact_evidence)
    require(inventory.get('completed') is True and inventory.get('version') == args.library_version, "Incomplete or different preview candidate")
    contracts.validate_repository(repository, inventory)
    library_commit = inventory["sourceCommit"]
    for row in inventory["artifacts"]:
        coordinate = row['coordinates']
        if coordinate['type'] != 'jar' or coordinate['classifier'] is not None: continue
        name = coordinate['artifactId']; artifact = repository/row['path']
        digest = hashlib.sha256(artifact.read_bytes()).hexdigest()
        require(digest == row["sha256"], "Installed artifact differs from supplied source/build inventory: " + name)
        library_artifacts[name] = digest
    require(len(library_artifacts) == 8, "Require all eight installed library binaries")
available = forks.host_free_bytes()
required = (2560 if args.application == 'jhipster' else 2048) * 1024 * 1024
(output/'admission.json').write_text(json.dumps(dict(hostFreeBytes=available, requiredHostBytes=required,
                                                  admitted=available >= required), indent=2)+'\n')
if available < required:
    raise SystemExit('BLOCKED_HEADROOM before application/Docker launch; preserve this attempt')
env = os.environ | {"TESTCONTAINERS_RYUK_DISABLED": "true",
                   "TESTCONTAINERS_REUSE_ENABLE": "false",
                   "MAVEN_OPTS": "-Xmx512m -XX:ActiveProcessorCount=2 -Duser.timezone=UTC"}
if os.name == 'nt': env['DOCKER_HOST'] = 'npipe:////./pipe/docker_engine_linux'


def docker(*words, missing=False):
    result = subprocess.run(["docker", *words], env=env, capture_output=True, text=True, timeout=20)
    kind = words[0] if words[0] in ('volume', 'network') else 'container'
    identity = words[-1]
    absent = forks.missing_owned_resource(result.stderr, kind, identity)
    if kind == 'network' and re.fullmatch('[a-f0-9]{64}', identity):
        absent = re.fullmatch(r'(?:Error response from daemon: )?network '+re.escape(identity)+r' not found', result.stderr.strip(), re.IGNORECASE) is not None
    if result.returncode and missing and absent:
        return ""
    if result.returncode:
        raise RuntimeError("Docker diagnostic failed: " + words[0])
    return result.stdout.strip()


def inspect(identity):
    require(re.fullmatch(r"[0-9a-f]{64}", identity) is not None, "Only canonical full container IDs are accepted")
    template = '{"id":{{json .Id}},"image":{{json .Image}},"created":{{json .Created}},"running":{{json .State.Running}},"startedAt":{{json .State.StartedAt}},"ports":{{json .NetworkSettings.Ports}},"labels":{{json .Config.Labels}},"networks":{{json .NetworkSettings.Networks}},"mounts":{{json .Mounts}}}'
    text = docker("inspect", "--format", template, identity, missing=True)
    info = json.loads(text) if text else None
    require(info is None or info["id"] == identity, "Inspected canonical container ID must match the recorded full ID")
    return info


def literal(value):
    return "'" + str(value).replace("'", "''") + "'"


before = set(docker("ps", "-aq", "--no-trunc").splitlines())
daemon_id = docker('info', '--format', '{{.ID}}')
require(bool(daemon_id), 'Missing Docker daemon identity')
project = "tb-resource-" + uuid.uuid4().hex
env["COMPOSE_PROJECT_NAME"] = project
images = {r["name"]: r["imageId"] for r in json.loads(args.image_evidence.read_text())["windowsImages"]} if args.image_evidence else {}
expected_image = None
if args.application == "petclinic":
    arguments = ["-Dtest=PostgresIntegrationTests", "-DargLine=-Xmx512m -XX:ActiveProcessorCount=2 -Duser.timezone=UTC", "test"]
    report = checkout / "target/surefire-reports/TEST-org.springframework.samples.petclinic.PostgresIntegrationTests.xml"
    expected_tests = 2 if args.mode == "original" else 3
    if args.mode == "original":
        original_image=args.original_postgres_image or "postgres:17.5"
        if args.original_postgres_image:require(images.get('postgres')==original_image, 'Baseline image differs from the supplied candidate runtime inventory')
        compose = output / "compose.yaml"
        compose.write_text(json.dumps({"name": project, "services": {"postgres": {
            "image": original_image, "ports": ["127.0.0.1::5432"],
            **({"labels": {"org.springframework.boot.service-connection":"postgres"}} if args.original_postgres_image else {}),
            "environment": {"POSTGRES_PASSWORD": "petclinic", "POSTGRES_USER": "petclinic", "POSTGRES_DB": "petclinic"}}}}, indent=2), newline="\n")
        arguments.insert(0, "-Dspring.docker.compose.file=" + str(compose))
        expected_image = docker("image", "inspect", "--format", "{{.Id}}", original_image)
    else:
        expected_image = images["postgres"]
elif args.application == "jhipster":
    arguments = ["-Pprod", "-Dskip.npm=true", "-Dskip.installnodenpm=true", "-Dtest=__NoUnitTestsSelected__",
                 "-Dsurefire.failIfNoSpecifiedTests=false", "-Dit.test=BankAccountResourceIT", "verify"]
    report = checkout / "target/failsafe-reports/TEST-io.github.jhipster.sample.web.rest.BankAccountResourceIT.xml"
    expected_tests = 17 if args.mode == "original" else 18
    expected_image = docker("image", "inspect", "--format", "{{.Id}}", "postgres:17.4") if args.mode == "original" else images["postgres"]
else:
    arguments = ["-pl", "payment-service", "-am", "-Dtest=PaymentComponentTests", "-Dsurefire.failIfNoSpecifiedTests=false",
                 "-DargLine=-Xmx512m -XX:ActiveProcessorCount=2 -Duser.timezone=UTC", "test"]
    report = checkout / "payment-service/target/surefire-reports/TEST-pl.piomin.payment.PaymentComponentTests.xml"
    expected_tests = 3 if args.mode == "original" else 4
    expected_image = images["kafka"] if args.mode == "adapted" else None

if args.business_methods:
    arguments=select_business_arguments(arguments,methods)
    expected_tests=2
if args.clean:arguments.insert(0,"clean")
query = output / "processes.ps1"
query.write_text(r'''param([int]$RootId)
$table = @(Get-CimInstance Win32_Process | Select-Object ProcessId,ParentProcessId,Name)
$ids = [System.Collections.Generic.HashSet[int]]::new()
[void]$ids.Add($RootId)
do { $changed=$false; foreach($item in $table) { if($ids.Contains([int]$item.ParentProcessId) -and $ids.Add([int]$item.ProcessId)) { $changed=$true } } } while($changed)
$rows=@(foreach($item in $table) {
  if($ids.Contains([int]$item.ProcessId) -and $item.Name -in @('java.exe','javaw.exe')) {
    try { $p=Get-Process -Id $item.ProcessId -ErrorAction Stop
      [pscustomobject]@{pid=$p.Id;start=$p.StartTime.ToUniversalTime().ToString('o');workingSet=$p.WorkingSet64;privateBytes=$p.PrivateMemorySize64;cpuSeconds=$p.TotalProcessorTime.TotalSeconds;handles=$p.HandleCount;threads=$p.Threads.Count}
    } catch { }
  }
})
ConvertTo-Json -InputObject $rows -Compress
''', newline="\n")
launcher = output / "launch.ps1"
maven_command = shutil.which("mvn.cmd" if os.name == 'nt' else 'mvn')
require(maven_command is not None, 'Maven launcher is unavailable')
maven = Path(maven_command).resolve()
selected_settings = ['--settings', str(args.maven_settings.resolve())] if args.maven_settings else []
maven_arguments = ["-B", "-ntp", *selected_settings, "-Dapi.version=1.44", "-Dmaven.repo.local="+str(repository), *arguments]
launcher.write_text("& " + literal(maven) + " " + " ".join(map(literal, maven_arguments)) + "\nexit $LASTEXITCODE\n", newline="\n")
launch_command = ["powershell.exe", "-NoProfile", "-NonInteractive", "-File", str(launcher)] if os.name == 'nt' else [str(maven), *maven_arguments]
owned, streams, java_samples, cpu, observed_candidates = {}, {}, [], {}, {}
started_wall = time.time()
started = time.monotonic()
stop = threading.Event()
failure = None
process = None


def linux_process_samples(root_pid):
    """Read selected descendants only; no command lines, environments or process mutation."""
    ticks = os.sysconf('SC_CLK_TCK'); page = os.sysconf('SC_PAGE_SIZE')
    boot = next(int(line.split()[1]) for line in Path('/proc/stat').read_text().splitlines() if line.startswith('btime '))
    table = {}
    for directory in Path('/proc').iterdir():
        if not directory.name.isdecimal(): continue
        try:
            text = (directory/'stat').read_text(); end = text.rfind(')'); fields = text[end+2:].split()
            table[int(directory.name)] = (text[text.find('(')+1:end], fields)
        except (FileNotFoundError, ProcessLookupError): continue
    selected = {root_pid}
    while True:
        found = {pid for pid, (_, fields) in table.items() if int(fields[1]) in selected}
        if found <= selected: break
        selected.update(found)
    result = []
    for pid in selected:
        if pid not in table or table[pid][0] != 'java': continue
        fields = table[pid][1]; directory = Path('/proc')/str(pid)
        try:
            memory = dict(line.split(':', 1) for line in (directory/'smaps_rollup').read_text().splitlines() if ':' in line)
            private = sum(int(memory[key].split()[0]) for key in ('Private_Clean', 'Private_Dirty')) * 1024
            result.append(dict(pid=pid, start=dt.datetime.fromtimestamp(boot+int(fields[19])/ticks, dt.timezone.utc).isoformat(),
                               workingSet=int(fields[21])*page, privateBytes=private,
                               cpuSeconds=(int(fields[11])+int(fields[12]))/ticks,
                               handles=len(list((directory/'fd').iterdir())), threads=int(fields[17])))
        except (FileNotFoundError, ProcessLookupError): continue
    return result


def stream_stats(identity, state):
    log = output / ("docker-" + identity + ".log")
    with log.open("w", encoding="utf-8", newline="\n") as file:
        child = subprocess.Popen(["docker", "stats", "--no-trunc", "--format", "{{json .}}", identity], env=env,
                                 stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
        state["process"] = child
        if stop.is_set():child.terminate()
        try:
            for line in child.stdout:
                file.write(line);file.flush()
                plain = re.sub(r"\x1b\[[0-?]*[ -/]*[@-~]", "", line).strip()
                if plain.startswith("{"):
                    row = json.loads(plain)
                    require(row["ID"] == identity, "Stats row has a different container ID")
                    if row["CPUPerc"] == "--" and row["MemUsage"] == "-- / --":
                        info = inspect(identity)
                        require(info is None or not info["running"], "Metrics unavailable while owned container is running")
                        state["stoppedDisplayObserved"] = {"elapsedMillis":round((time.monotonic()-started)*1000),
                                                           "containerAbsent":info is None}
                        child.terminate()
                        break
                    require(re.fullmatch(r"[\d.]+%", row["CPUPerc"]) is not None, "Invalid CPU observation")
                    state["samples"].append({"elapsedMillis": round((time.monotonic()-started)*1000), **row})
            state["exit"] = child.wait()
            if not stop.is_set():
                info = inspect(identity)
                state["endedWithContainerStoppedOrAbsent"] = info is None or not info["running"]
                if info is not None and info["running"]:state["error"]="StreamEndedWhileContainerRunning"
        except BaseException as error:
            state["error"] = type(error).__name__


try:
    with (output / "workload.log").open("wb") as log:
        process = subprocess.Popen(launch_command, cwd=checkout, env=env, stdout=log, stderr=subprocess.STDOUT)
        while process.poll() is None:
            if time.monotonic()-started > 600:
                raise TimeoutError("Owned application command exceeded observation window; preserve process/manifest handles")
            if args.timing_only:sample=[]
            elif os.name == 'nt':
                result = subprocess.run(["powershell.exe", "-NoProfile", "-NonInteractive", "-File", str(query), str(process.pid)], capture_output=True, text=True, timeout=20, check=True)
                sample = json.loads(result.stdout) if result.stdout.strip() else []
            else: sample = linux_process_samples(process.pid)
            if sample:
                java_samples.append({"elapsedMillis": round((time.monotonic()-started)*1000), "processes": sample})
                for item in sample:
                    cpu[item["pid"], item["start"]] = item["cpuSeconds"]
            candidates = set(re.findall(r"is starting:\s*([0-9a-f]{64})", (output/"workload.log").read_text(errors="replace")))
            if args.application == "petclinic" and args.mode == "original":
                candidates.update(docker("ps", "-aq", "--no-trunc", "--filter", "label=com.docker.compose.project="+project).splitlines())
            for manifest in (Path.home()/".testbranch/coordinator").glob("run-*/owner.json"):
                try:
                    if manifest.stat().st_mtime < started_wall:continue
                    owner = json.loads(manifest.read_text())
                except FileNotFoundError:
                    continue
                if any(pid == owner.get("coordinatorPid") for pid, _ in cpu) or (args.timing_only and owner.get("coordinatorPid")==process.pid):
                    candidates.update(owner[k] for k in ("postgresContainerId", "kafkaContainerId") if k in owner)
            for identity in candidates - owned.keys():
                observed_candidates[identity] = dict(id=identity, ownershipState='UNVERIFIED', observedAt=dt.datetime.now(dt.timezone.utc).isoformat())
                (output/'ownership-observation.json').write_text(json.dumps(dict(daemonId=daemon_id, candidates=observed_candidates), indent=2)+'\n')
                require(identity not in before, "Refuse a pre-existing resource")
                info = inspect(identity)
                observed_candidates[identity]['inspection'] = info
                (output/'ownership-observation.json').write_text(json.dumps(dict(daemonId=daemon_id, candidates=observed_candidates), indent=2)+'\n')
                if info is None:
                    raise RuntimeError("Owned container disappeared before provenance/sampling was captured")
                created = dt.datetime.fromisoformat(info["created"].replace("Z", "+00:00")).timestamp()
                require(created >= started_wall-5, "Unexpected resource creation time")
                if args.application == "petclinic" and args.mode == "original":
                    require(info["labels"].get("com.docker.compose.project") == project, "Compose provenance mismatch")
                info['anonymousVolumes'] = []
                for mount in info['mounts']:
                    if mount.get('Type') != 'volume': continue
                    name = mount.get('Name', '')
                    require(re.fullmatch('[a-f0-9]{64}', name) is not None, 'Unexpected named volume; explicit ownership qualification required')
                    volume = json.loads(docker('volume', 'inspect', name))[0]
                    require(volume.get('Name') == name and volume.get('Driver') == 'local' and volume.get('CreatedAt'), 'Missing immutable anonymous-volume identity')
                    info['anonymousVolumes'].append({key: volume[key] for key in ('Name', 'Driver', 'CreatedAt')})
                owned[identity] = info
                observed_candidates[identity]['ownershipState'] = 'OBSERVED; explicit Compose nonce or provider cleanup required'
                (output/'ownership-observation.json').write_text(json.dumps(dict(daemonId=daemon_id, candidates=observed_candidates), indent=2)+'\n')
                # Preserve independently verified Compose ownership before rejecting an unexpected image.
                # A failed equivalence gate must still allow exact nonce/CID cleanup after the owned Maven process exits.
                require(info["image"] == expected_image, "Unexpected image identity; provide matching --image-evidence")
            for identity, info in owned.items():
                if args.timing_only:
                    if not info.get("observedRunning"):
                        current=inspect(identity)
                        if current is not None and current["running"]:
                            info["networks"]=current["networks"];info["ports"]=current["ports"];info["observedRunning"]=True
                    continue
                current = inspect(identity) if identity not in streams else None
                if current is not None and current["running"]:
                    info["networks"] = current["networks"]
                    state = {"samples": []};streams[identity] = state
                    thread = threading.Thread(target=stream_stats, args=(identity, state), daemon=True)
                    state["thread"] = thread;thread.start()
            stop.wait(0.2)
    command_millis = round((time.monotonic()-started)*1000)
    require(process.returncode == 0, "Application Maven command failed")
    require(report.exists() and report.stat().st_mtime >= started_wall-2, "Missing fresh application report")
    suite, tests = reports.validated_suite(report)
    require(tests == {"tests":expected_tests, "failures":0, "errors":0, "skipped":0}, "Unexpected application test counts: " + str(tests))
    if args.mode == 'adapted': contracts.validate_repository(repository, inventory)
    require(args.timing_only or len(java_samples) >= 3, "Insufficient Java process observations")
except BaseException as error:
    failure = type(error).__name__
    raise
finally:
    stop.set()
    for state in streams.values():
        child = state.get("process")
        if child is not None and child.poll() is None:child.terminate()
        state["thread"].join(10)
        if state["thread"].is_alive() or (child is not None and child.poll() is None):
            state["error"] = "SamplerDidNotStop"
    # Cleanup requires the exact new ID, original image and provenance; names alone never authorize it.
    cleanup = []
    cleanup_errors = []
    if process is not None and process.poll() is None and failure is not None:
        # Keep the original operation deadline; do not abandon a still-running owned Maven process
        # merely because its observer rejected diagnostics. Never kill only its shell parent.
        remaining=max(0,600-(time.monotonic()-started))
        try:process.wait(timeout=remaining)
        except subprocess.TimeoutExpired:cleanup_errors.append(dict(state='Owned Maven process PENDING; handle and ownership retained'))
    try:
        if report.is_file():shutil.copyfile(report,output/report.name)
    except OSError as retention:
        cleanup_errors.append(dict(state='Original XML remains at its source; retention copy failed',failureClass=type(retention).__name__))
    try: same_daemon = docker('info', '--format', '{{.ID}}') == daemon_id
    except Exception as unavailable:
        same_daemon = False; cleanup_errors.append(dict(failureClass=type(unavailable).__name__, state='Docker daemon identity unavailable; cleanup refused'))
    if not same_daemon: cleanup_errors.append(dict(state='Docker daemon identity changed or unavailable; ownership retained'))
    if same_daemon and process is not None and process.poll() is not None:
        for identity, original in owned.items():
            try:
                info = inspect(identity)
                if info is not None:
                    require(identity not in before and original["id"] == identity, "Container ownership provenance mismatch")
                    require(info["image"] == original["image"] and info["created"] == original["created"], "Container identity changed")
                    require(info["labels"] == original["labels"], "Container provenance labels changed")
                    require(info['mounts'] == original['mounts'], 'Recorded volume bindings changed')
                    original['networks']=info['networks']
                    # Compose's per-invocation nonce is verified ownership. Other applications must
                    # complete their own registered cleanup; a log line alone never authorizes deletion.
                    require(args.application == 'petclinic' and args.mode == 'original'
                            and info['labels'].get('com.docker.compose.project') == project,
                            'Provider cleanup unresolved; retain exact ownership for explicit recovery')
                    docker("rm", "--force", "--volumes", identity)
                require(inspect(identity) is None, "Owned container remains after cleanup")
                for volume in original['anonymousVolumes']:
                    require(not docker('volume', 'inspect', volume['Name'], missing=True), 'Owned anonymous volume remains after cleanup')
                cleanup.append(identity)
            except BaseException as error:
                cleanup_errors.append({"id":identity,"failureClass":type(error).__name__})
        network_ids = {network["NetworkID"] for info in owned.values() for network in (info["networks"] or {}).values()}
        if args.application == "petclinic" and args.mode == "original":
            for identity in network_ids:
                try:
                    raw = docker("network", "inspect", identity, missing=True)
                    if raw:
                        network = json.loads(raw)[0]
                        require(network["Labels"].get("com.docker.compose.project") == project and not network["Containers"], "Network ownership/endpoints changed")
                        docker("network", "rm", identity)
                except BaseException as error:
                    cleanup_errors.append({"id":identity,"failureClass":type(error).__name__})
    def memory(text):
        number, unit = re.fullmatch(r"([\d.]+)\s*(B|KiB|MiB|GiB|kB|MB|GB)", text.split("/")[0].strip()).groups()
        return round(float(number)*{"B":1,"KiB":1024,"MiB":1024**2,"GiB":1024**3,"kB":1000,"MB":1000**2,"GB":1000**3}[unit])
    observations = [row for state in streams.values() if not state["thread"].is_alive() for row in state["samples"]]
    valid_resources = (expected_image is None and not owned) or (len(owned)==1 and ((args.timing_only and all(info.get("observedRunning") for info in owned.values())) or bool(observations)
                         and all(state["samples"] and not state.get("error") for state in streams.values())))
    if failure is None and (cleanup_errors or not valid_resources):failure="IncompleteResourceObservationOrCleanup"
    result = {"application":args.application,"mode":args.mode,"upstreamCommit":revision,
              "testbranchLibrarySourceCommit":library_commit,"verifiedInstalledBinaryArtifacts":library_artifacts,
              "libraryVersion":args.library_version,"dockerDaemonId":daemon_id,
              "versionedPatchSha256":hashlib.sha256(versioned_patch.read_bytes()).hexdigest() if args.mode=='adapted' else None,
              "libraryArtifactEvidenceSha256":hashlib.sha256(args.library_artifact_evidence.read_bytes()).hexdigest() if args.library_artifact_evidence else None,
              "observerSha256":observer_sha,
              "platform":sys.platform,"measurement":"timing" if args.timing_only else "profile",
              "selectedOriginalMethods":methods if args.business_methods else None,"cleanBuild":args.clean,
              "complete":failure is None,"failureClass":failure,"commandExit":process.returncode if process else None,
              "ownedLauncherPid":process.pid if process else None,"cleanupErrors":cleanup_errors,
              "launcherStillAlive":process is not None and process.poll() is None,
              "observedCandidateIds":list(observed_candidates),
              "commandElapsedMillis":locals().get("command_millis"),"tests":locals().get("tests"),
              "javaSamples":java_samples,"javaMaxObservedWorkingSetSumBytes":None if args.timing_only else max((sum(p["workingSet"] for p in s["processes"]) for s in java_samples),default=0),
              "javaMaxObservedPrivateBytesSum":None if args.timing_only else max((sum(p["privateBytes"] for p in s["processes"]) for s in java_samples),default=0),
              "javaObservedCpuSeconds":None if args.timing_only else sum(cpu.values()),"ownedContainers":list(owned.values()),
              "ownedContainersVerifiedAbsent":cleanup,"providerSamples":observations,
              "streamDiagnostics":{identity:{k:state.get(k) for k in ("error","exit","endedWithContainerStoppedOrAbsent","stoppedDisplayObserved")}
                                   for identity,state in streams.items()},
              "providerMaxObservedMemoryBytes":None if args.timing_only else max((memory(r["MemUsage"]) for r in observations),default=0),
              "providerMaxObservedCpuPercent":None if args.timing_only else max((float(r["CPUPerc"].rstrip("%")) for r in observations),default=0),
              "limits":["Resource profile passes are observational; timing-only mode retains minimal ownership observation, with no CPU/RAM profiling",
                        "Comparisons require identical explicit business-method selections, image IDs and clean/cache policy",
                        "Added peer test is present only when selectedOriginalMethods is null",
                        "Windows private bytes are committed process memory; Linux private bytes are private resident pages from smaps_rollup",
                        "Adapted source retains an added peer method; equivalent-work selection can exclude it explicitly",
                        "Separate sampled Java working-set/private-memory and Docker maxima are not an aligned total peak",
                        "Java working sets can double-count shared pages; process CPU is last-observed, not an exact total",
                        "Observer overhead affects this pass; earlier unprofiled adoption timings are separate",
                        "Original payment broker is embedded in its test JVM; adapted broker runs in Docker"]}
    (output/"summary.json").write_text(json.dumps(result,indent=2)+"\n",encoding="utf-8",newline="\n")

require(failure is None, "Resource observation or cleanup incomplete; preserve summary and handles")
print(json.dumps({"application":args.application,"mode":args.mode,"tests":tests,"ownedContainersAbsent":len(cleanup)}))
