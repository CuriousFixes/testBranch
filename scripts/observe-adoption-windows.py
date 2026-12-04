"""Observe one pinned external test run on Windows; only explicit new owned IDs are cleaned."""
import argparse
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
import uuid
import xml.etree.ElementTree as ET

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("application", choices=("petclinic", "jhipster", "kafka-microservices"))
parser.add_argument("mode", choices=("original", "adapted"))
parser.add_argument("checkout", type=Path)
parser.add_argument("output", type=Path)
args = parser.parse_args()
assert os.name == "nt", "This observer uses Windows process counters"
root = Path(__file__).resolve().parents[1]
checkout = args.checkout.resolve()
output = args.output.resolve()
output.mkdir(parents=True, exist_ok=False)
metadata = next(a for a in json.loads((root / "docs/evidence/advanced/adoption-patches.json").read_text())
                if a["application"] == args.application)
revision = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=checkout, text=True).strip()
assert revision == metadata["upstream_commit"]
if args.mode == "original":
    assert not subprocess.check_output(["git", "status", "--porcelain"], cwd=checkout, text=True).strip()
env = os.environ | {"DOCKER_HOST": "npipe:////./pipe/docker_engine_linux", "TESTCONTAINERS_RYUK_DISABLED": "true",
                   "TESTCONTAINERS_REUSE_ENABLE": "false",
                   "MAVEN_OPTS": "-Xmx512m -XX:ActiveProcessorCount=2 -Duser.timezone=UTC"}


def docker(*words, missing=False):
    result = subprocess.run(["docker", *words], env=env, capture_output=True, text=True, timeout=20)
    absent = "no such object:" in result.stderr.lower() or "no such container:" in result.stderr.lower()
    absent = absent or (words[0] == "network" and "not found" in result.stderr.lower())
    if result.returncode and missing and absent:
        return ""
    if result.returncode:
        raise RuntimeError("Docker diagnostic failed: " + words[0])
    return result.stdout.strip()


def inspect(identity):
    template = '{"id":{{json .Id}},"image":{{json .Image}},"created":{{json .Created}},"running":{{json .State.Running}},"labels":{{json .Config.Labels}},"networks":{{json .NetworkSettings.Networks}}}'
    text = docker("inspect", "--format", template, identity, missing=True)
    return json.loads(text) if text else None


def literal(value):
    return "'" + str(value).replace("'", "''") + "'"


before = set(docker("ps", "-aq", "--no-trunc").splitlines())
project = "tb-resource-" + uuid.uuid4().hex
env["COMPOSE_PROJECT_NAME"] = project
images = {r["name"]: r["imageId"] for r in json.loads((root / "docs/evidence/advanced/security-63.json").read_text())["windowsImages"]}
expected_image = None
if args.application == "petclinic":
    arguments = ["-Dtest=PostgresIntegrationTests", "-DargLine=-Xmx512m -XX:ActiveProcessorCount=2 -Duser.timezone=UTC", "test"]
    report = checkout / "target/surefire-reports/TEST-org.springframework.samples.petclinic.PostgresIntegrationTests.xml"
    expected_tests = 2 if args.mode == "original" else 3
    if args.mode == "original":
        compose = output / "compose.yaml"
        compose.write_text(json.dumps({"name": project, "services": {"postgres": {
            "image": "postgres:17.5", "ports": ["127.0.0.1::5432"],
            "environment": {"POSTGRES_PASSWORD": "petclinic", "POSTGRES_USER": "petclinic", "POSTGRES_DB": "petclinic"}}}}, indent=2), newline="\n")
        arguments.insert(0, "-Dspring.docker.compose.file=" + str(compose))
        expected_image = docker("image", "inspect", "--format", "{{.Id}}", "postgres:17.5")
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
maven = Path(shutil.which("mvn.cmd")).resolve()
launcher.write_text("& " + literal(maven) + " " + " ".join(map(literal, ["-B", "-ntp", "-Dapi.version=1.44", *arguments])) + "\nexit $LASTEXITCODE\n", newline="\n")
owned, streams, java_samples, cpu = {}, {}, [], {}
started_wall = time.time()
started = time.monotonic()
stop = threading.Event()
failure = None
process = None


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
                    assert row["ID"] == identity
                    if row["CPUPerc"] == "--" and row["MemUsage"] == "-- / --":
                        info = inspect(identity)
                        assert info is None or not info["running"], "Metrics unavailable while owned container is running"
                        state["stoppedDisplayObserved"] = {"elapsedMillis":round((time.monotonic()-started)*1000),
                                                           "containerAbsent":info is None}
                        child.terminate()
                        break
                    assert re.fullmatch(r"[\d.]+%", row["CPUPerc"])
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
        process = subprocess.Popen(["powershell.exe", "-NoProfile", "-NonInteractive", "-File", str(launcher)], cwd=checkout, env=env, stdout=log, stderr=subprocess.STDOUT)
        while process.poll() is None:
            if time.monotonic()-started > 600:
                raise TimeoutError("Owned application command exceeded observation window; preserve process/manifest handles")
            result = subprocess.run(["powershell.exe", "-NoProfile", "-NonInteractive", "-File", str(query), str(process.pid)], capture_output=True, text=True, timeout=20, check=True)
            sample = json.loads(result.stdout) if result.stdout.strip() else []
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
                if any(pid == owner.get("coordinatorPid") for pid, _ in cpu):
                    candidates.update(owner[k] for k in ("postgresContainerId", "kafkaContainerId") if k in owner)
            for identity in candidates - owned.keys():
                assert identity not in before, "Refuse a pre-existing resource"
                info = inspect(identity)
                if info is None:
                    raise RuntimeError("Owned container disappeared before provenance/sampling was captured")
                assert info["image"] == expected_image, "Unexpected image identity"
                created = dt.datetime.fromisoformat(info["created"].replace("Z", "+00:00")).timestamp()
                assert created >= started_wall-5, "Unexpected resource creation time"
                if args.application == "petclinic" and args.mode == "original":
                    assert info["labels"].get("com.docker.compose.project") == project
                owned[identity] = info
            for identity, info in owned.items():
                current = inspect(identity) if identity not in streams else None
                if current is not None and current["running"]:
                    info["networks"] = current["networks"]
                    state = {"samples": []};streams[identity] = state
                    thread = threading.Thread(target=stream_stats, args=(identity, state), daemon=True)
                    state["thread"] = thread;thread.start()
            stop.wait(0.2)
    command_millis = round((time.monotonic()-started)*1000)
    assert process.returncode == 0, "Application Maven command failed"
    assert report.exists() and report.stat().st_mtime >= started_wall-2, "Missing fresh application report"
    suite = ET.parse(report).getroot()
    tests = {key:int(suite.get(key, "0")) for key in ("tests", "failures", "errors", "skipped")}
    assert tests == {"tests":expected_tests, "failures":0, "errors":0, "skipped":0}, tests
    assert len(java_samples) >= 3, "Insufficient Java process observations"
except BaseException as error:
    failure = type(error).__name__
    raise
finally:
    stop.set()
    for state in streams.values():
        child = state.get("process")
        if child is not None and child.poll() is None:child.terminate()
        state["thread"].join(10)
    # Cleanup requires the exact new ID, original image and provenance; names alone never authorize it.
    cleanup = []
    cleanup_errors = []
    if process is not None and process.poll() is not None:
        for identity, original in owned.items():
            try:
                info = inspect(identity)
                if info is not None:
                    assert info["image"] == original["image"] and info["created"] == original["created"]
                    assert info["labels"] == original["labels"]
                    docker("rm", "--force", "--volumes", identity)
                assert inspect(identity) is None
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
                        assert network["Labels"].get("com.docker.compose.project") == project and not network["Containers"]
                        docker("network", "rm", identity)
                except BaseException as error:
                    cleanup_errors.append({"id":identity,"failureClass":type(error).__name__})
    def memory(text):
        number, unit = re.fullmatch(r"([\d.]+)\s*(B|KiB|MiB|GiB|kB|MB|GB)", text.split("/")[0].strip()).groups()
        return round(float(number)*{"B":1,"KiB":1024,"MiB":1024**2,"GiB":1024**3,"kB":1000,"MB":1000**2,"GB":1000**3}[unit])
    observations = [row for state in streams.values() for row in state["samples"]]
    valid_resources = (expected_image is None and not owned) or (len(owned)==1 and bool(observations)
                         and all(state["samples"] and not state.get("error") for state in streams.values()))
    if failure is None and (cleanup_errors or not valid_resources):failure="IncompleteResourceObservationOrCleanup"
    result = {"application":args.application,"mode":args.mode,"upstreamCommit":revision,
              "testbranchLibrarySourceCommit":"2624f2f69770f7cdf829dc452817540a895cd9da",
              "observerSha256":hashlib.sha256(Path(__file__).read_bytes()).hexdigest(),
              "complete":failure is None,"failureClass":failure,"commandExit":process.returncode if process else None,
              "ownedLauncherPid":process.pid if process else None,"cleanupErrors":cleanup_errors,
              "commandElapsedMillis":locals().get("command_millis"),"tests":locals().get("tests"),
              "javaSamples":java_samples,"javaMaxObservedWorkingSetSumBytes":max((sum(p["workingSet"] for p in s["processes"]) for s in java_samples),default=0),
              "javaMaxObservedPrivateBytesSum":max((sum(p["privateBytes"] for p in s["processes"]) for s in java_samples),default=0),
              "javaObservedCpuSeconds":sum(cpu.values()),"ownedContainers":list(owned.values()),
              "ownedContainersVerifiedAbsent":cleanup,"providerSamples":observations,
              "streamDiagnostics":{identity:{k:v for k,v in state.items() if k not in ("process","thread","samples")}
                                   for identity,state in streams.items()},
              "providerMaxObservedMemoryBytes":max((memory(r["MemUsage"]) for r in observations),default=0),
              "providerMaxObservedCpuPercent":max((float(r["CPUPerc"].rstrip("%")) for r in observations),default=0),
              "limits":["One observational resource pass per setup; no statistical or causal performance comparison",
                        "Adapted class includes one additional peer-isolation assertion",
                        "Separate sampled Java working-set/private-memory and Docker maxima are not an aligned total peak",
                        "Java working sets can double-count shared pages; process CPU is last-observed, not an exact total",
                        "Observer overhead affects this pass; earlier unprofiled adoption timings are separate",
                        "Original payment broker is embedded in its test JVM; adapted broker runs in Docker"]}
    (output/"summary.json").write_text(json.dumps(result,indent=2)+"\n",encoding="utf-8",newline="\n")

assert failure is None, "Resource observation or cleanup incomplete; preserve summary and handles"
print(json.dumps({"application":args.application,"mode":args.mode,"tests":tests,"ownedContainersAbsent":len(cleanup)}))
