# Versioned Spring fork qualification

This is functional reliability qualification, not a timing benchmark or a release
publisher. The [workflow](../../.github/workflows/versioned-forks.yml) pins Maven
3.9.16 by its official distribution SHA-512, uses Java 21 and prepares unique
`0.1.0-audit.<source-commit-prefix>` coordinates from an immutable Git archive.

```powershell
python -I scripts/qualify-versioned-forks.py prepare --source HEAD --destination .audit/fork-experiment
python -I scripts/qualify-versioned-forks.py run --experiment .audit/fork-experiment --forks 4 --attempt 1
```

Preparation builds binary/source/Javadoc archives for eight libraries and nine
POMs (33 files), checks coordinates and expected public API entries, and preserves
all transformations and hashes. Every run starts with those bare 33 files in a
new local repository. Its read-only dependency cache excludes every
`io/curiousfixes/` path, so it cannot recover an omitted TestBranch artifact.
No deploy, signing, release-profile activation or upload command exists.

The independent Spring fixture retains its JPA/Flyway, Spring Kafka and Spring
Data Redis business assertions. Both test plugins and their overlap witnesses
use the requested actual fork count. One/two/four forks run the original four
worker classes per phase plus the executable-JAR test: nine tests. The eight-fork
variant explicitly generates four additional inherited worker classes per phase,
with file hashes recorded, and runs 17 tests. Its workload is larger; cross-row
wall times are not speedup measurements. Eight is never silently reduced to four.

Host admission requires 1280 MiB plus 384 MiB per requested fork. Docker engine
capacity is checked separately. Refused attempts retain `BLOCKED_HEADROOM` or
`BLOCKED_ENGINE_HEADROOM` and launch no Maven consumer. A guard refusal is not a
library failure or pass. Existing attempts are never overwritten.

A read-only Docker event observer records selected lifecycle actions, exact
container/image/session identities, published ports and created anonymous-volume
identities before cleanup. Events omit exec-command bodies and arbitrary labels.
Owner manifests establish the matching run session; the observer never deletes
infrastructure. A pass requires actual fork PID cardinality, expected nonempty
JUnit reports, independent worker resource identities, unchanged artifact hashes,
observer termination and absence of every recorded owned container/anonymous volume.
Original private run/discovery files and generated dependency repositories are
excluded from CI uploads.

A launcher deadline does not imply cancellation of its Java children. On deadline,
the attempt remains incomplete with a tracked launcher and retained witnesses for
explicit recovery; it does not kill only a shell parent and report cleanup.
Automatic orphan recovery is not claimed. Windows/private permissions and Linux
mode restrictions apply to local evidence directories.

[Ten synthetic contract controls](../../scripts/tests/test_versioned_probe_contract.py)
reject corrupt/missing inventories, coordinate/content/hash mismatches, snapshot
candidate dependencies, traversal and ineffective fork parameterization. They
exercise admission before launch and remain effective under `python -O`. These
fixtures are checker tests, not compiled-library execution evidence.

Monotonic per-RPC/provisioning correlation instrumentation remains separate work.
Docker snapshots and a successful rerun alone do not establish an acquisition
bottleneck or resolve the historical Windows deadline. Source-exact full reactor,
security, upstream adoption and final preview gates remain separate.
