"""Build and qualify unpublished preview coordinates in an isolated source/repository directory."""
import argparse
import hashlib
import json
import re
import shutil
import subprocess
import sys
import zipfile
from pathlib import Path
from xml.etree import ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
LIBRARIES = ("core", "postgres", "junit5", "spring-boot", "redis", "kafka", "coordinator", "maven-extension")


def require(condition, message):
    if not condition:
        raise ValueError(message)


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def execute(arguments, cwd, log):
    with log.open("wb") as stream:
        result = subprocess.run(arguments, cwd=cwd, stdout=stream, stderr=subprocess.STDOUT, timeout=1800)
    require(result.returncode == 0, f"Command failed ({result.returncode}); preserve {log}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", default="HEAD", help="HEAD or a full immutable commit ID")
    parser.add_argument("--version", default="0.1.0-preview.1")
    parser.add_argument("--destination", required=True, type=Path, help="New directory; existing attempts are never overwritten")
    parser.add_argument("--dependency-cache", type=Path, help="Optional read-only file repository for third-party dependencies")
    args = parser.parse_args()
    require(re.fullmatch(r"HEAD|[a-f0-9]{40}", args.source), "Use HEAD or a canonical full commit")
    require(re.fullmatch(r"0\.1\.0-preview\.[1-9][0-9]*", args.version), "Use an explicit developer-preview version")
    source = subprocess.check_output(["git", "rev-parse", "--verify", args.source + "^{commit}"], cwd=ROOT, text=True).strip()
    destination = args.destination.resolve()
    require(not destination.exists(), "Destination exists; retain the previous attempt and choose another directory")
    if sys.platform == "win32":
        require(not any(character in str(destination) for character in '&|<>^%!"'), "Maven cmd paths cannot contain shell metacharacters")
    destination.mkdir(parents=True)
    manifest = {"sourceCommit": source, "version": args.version, "classification": "EXPERIMENTAL",
                "published": False, "completed": False, "transforms": [], "artifacts": [],
                "preparationScriptSha256": digest(Path(__file__)),
                "reliabilityReport": "https://github.com/CuriousFixes/testBranch/blob/main/docs/RELIABILITY_CLOSURE.md",
                "releaseRecommendation": "Manual maintainer testing only; retain unresolved incidents in the current reliability report"}
    inventory = destination / "candidate.json"
    inventory.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    archive = destination / "source.zip"
    with archive.open("wb") as stream:
        subprocess.run(["git", "archive", "--format=zip", source], cwd=ROOT, stdout=stream, check=True)
    manifest["sourceArchiveSha256"] = digest(archive)
    stage = destination / "source"
    stage.mkdir()
    with zipfile.ZipFile(archive) as package:
        for item in package.infolist():
            require((stage / item.filename).resolve().is_relative_to(stage), "Source archive escapes staging directory")
        package.extractall(stage)
    for path in sorted(stage.rglob("*.xml")):
        if path.name not in ("pom.xml", "extensions.xml"):
            continue
        original = path.read_bytes()
        changed = original.replace(b"0.1.0-SNAPSHOT", args.version.encode("ascii"))
        if changed != original:
            path.write_bytes(changed)
            manifest["transforms"].append({"path": path.relative_to(stage).as_posix(),
                                           "beforeSha256": hashlib.sha256(original).hexdigest(), "afterSha256": digest(path)})
    require(manifest["transforms"], "No snapshot coordinates found in the selected source")
    repository = destination / "maven-repository"
    build_repository = destination / "build-repository"
    maven = shutil.which("mvn")
    require(maven is not None, "Maven must be installed")
    options = [maven, "-B", "-ntp", "-Dmaven.repo.local=" + str(build_repository),
               "-Dtestbranch.central.skipUpload=true", "-Dgpg.skip=true"]
    if args.dependency_cache:
        cache = args.dependency_cache.resolve()
        require(cache.is_dir(), "Dependency cache does not exist")
        settings = ET.Element("settings")
        profile = ET.SubElement(ET.SubElement(settings, "profiles"), "profile")
        ET.SubElement(profile, "id").text = "read-only-dependency-cache"
        for plural, singular in (("repositories", "repository"), ("pluginRepositories", "pluginRepository")):
            entry = ET.SubElement(ET.SubElement(profile, plural), singular)
            ET.SubElement(entry, "id").text = "read-only-dependency-cache"
            ET.SubElement(entry, "url").text = cache.as_uri()
            ET.SubElement(ET.SubElement(entry, "snapshots"), "enabled").text = "false"
        ET.SubElement(ET.SubElement(settings, "activeProfiles"), "activeProfile").text = "read-only-dependency-cache"
        settings_path = destination / "dependency-cache-settings.xml"
        ET.ElementTree(settings).write(settings_path, encoding="utf-8", xml_declaration=True)
        options += ["--settings", str(settings_path)]
        manifest["thirdPartyDependencyCache"] = "read-only file repository; snapshots disabled"
    # No deploy, central-release activation, signing or upload command exists in this workflow.
    execute(options + ["-Partifacts,!central-release", "install", "-DskipTests", "-Dinvoker.skip=true"],
            stage, destination / "artifact-build.log")
    artifacts = []
    for artifact in ("testbranch-parent",) + tuple("testbranch-" + name for name in LIBRARIES):
        folder = build_repository / "io/curiousfixes" / artifact / args.version
        names = [f"{artifact}-{args.version}.pom"]
        if artifact != "testbranch-parent":
            names += [f"{artifact}-{args.version}{suffix}.jar" for suffix in ("", "-sources", "-javadoc")]
        for name in names:
            path = folder / name
            require(path.is_file() and path.stat().st_size > 0, f"Missing candidate artifact: {path}")
            if name.endswith(".jar"):
                expected = ".java" if "-sources.jar" in name else "index.html" if "-javadoc.jar" in name else ".class"
                with zipfile.ZipFile(path) as jar:
                    require(any(entry.endswith(expected) for entry in jar.namelist()), f"Artifact lacks {expected} content: {name}")
            copied = repository / path.relative_to(build_repository)
            copied.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(path, copied)
            require(digest(path) == digest(copied), "Candidate artifact copy differs")
            artifacts.append(copied)
            manifest["artifacts"].append({"path": copied.relative_to(repository).as_posix(), "sha256": digest(copied), "bytes": copied.stat().st_size})
    # Qualify the exact bare JAR/POM layout delivered in the ZIP, without build-repository metadata.
    consumer_options = [option.replace("-Dmaven.repo.local=" + str(build_repository), "-Dmaven.repo.local=" + str(repository)) for option in options]
    execute(consumer_options + ["-P!central-release", "clean", "verify"],
            stage / "examples/full-stack-spring", destination / "consumer.log")
    execute([sys.executable, "-I", str(stage / "scripts/verify-reference-application.py"), str(destination / "consumer.json")],
            stage, destination / "consumer-verification.log")
    manifest["consumer"] = json.loads((destination / "consumer.json").read_text())
    manifest["consumerArtifactInput"] = "24 JARs and 9 POMs copied into a separate repository before consumer execution"
    for item in manifest["artifacts"]:
        require(digest(repository / item["path"]) == item["sha256"], "Consumer replaced a candidate artifact")
    example_files = [path for path in (stage / "examples/full-stack-spring").rglob("*")
                     if path.is_file() and "target" not in path.relative_to(stage).parts]
    manifest["exampleFiles"] = [{"path": path.relative_to(stage).as_posix(), "sha256": digest(path)} for path in sorted(example_files)]
    ns = {"m": "http://maven.apache.org/POM/4.0.0"}
    parent = ET.parse(stage / "pom.xml").getroot()
    require(parent.findtext("m:properties/m:testbranch.central.skipUpload", namespaces=ns) == "true", "Central must default to no upload")
    central = next(profile for profile in parent.findall("m:profiles/m:profile", ns) if profile.findtext("m:id", namespaces=ns) == "central-release")
    require(central.findtext(".//m:autoPublish", namespaces=ns) == "false", "Central must disable automatic publication")
    manifest["central"] = {"skipUploadDefault": True, "autoPublish": False, "profileActivated": False, "signingSkipped": True}
    manifest["completed"] = True
    inventory.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    bundle = destination / f"testbranch-{args.version}-{source[:12]}.zip"
    with zipfile.ZipFile(bundle, "w", compression=zipfile.ZIP_DEFLATED) as output:
        output.write(inventory, "candidate.json")
        output.write(destination / "consumer.json", "consumer.json")
        output.write(Path(__file__), "prepare-developer-preview.py")
        output.write(stage / "scripts/verify-reference-application.py", "scripts/verify-reference-application.py")
        for path in example_files:
            output.write(path, path.relative_to(stage).as_posix())
        for path in artifacts:
            output.write(path, "repository/" + path.relative_to(repository).as_posix())
        for name in ("LICENSE", "NOTICE"):
            if (stage / name).is_file():
                output.write(stage / name, name)
        output.writestr("README.txt", "EXPERIMENTAL developer preview. Unpublished, unsigned local artifacts.\n"
                        "Source and version transformations: candidate.json. Independent consumer evidence: consumer.json.\n"
                        "Use the repository/ directory as an isolated Maven local repository; third-party dependencies still require resolution.\n"
                        "A qualified example with preview coordinates is included at examples/full-stack-spring/.\n"
                        "Current handoff and open incidents: https://github.com/CuriousFixes/testBranch/blob/main/docs/RELIABILITY_CLOSURE.md\n"
                        "Runtime source is immutable in candidate.json; later reliability reports may add incidents.\n")
    checksum = digest(bundle)
    bundle.with_suffix(".zip.sha256").write_text(checksum + "  " + bundle.name + "\n", encoding="ascii")
    print(json.dumps({"bundle": str(bundle), "sha256": checksum, "sourceCommit": source, "version": args.version,
                      "artifactFiles": len(artifacts), "published": False}, indent=2))


if __name__ == "__main__":
    main()
