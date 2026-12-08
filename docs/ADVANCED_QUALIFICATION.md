# Advanced qualification and current performance

**EXPERIMENTAL; overall release acceptance BLOCKED.** Current library source is `47865514c2b0aa90afae3b57dd8ce8881ff72018`. Historical model, stress, fault, soak and 576-trial benchmark details remain in [the preserved source-scoped report](ADVANCED_QUALIFICATION_HISTORY.md). Those results cannot qualify later changed code by themselves.

## Current actual-Maven-fork comparison

Library bytes: completed preview.4 at `47865514c2b0aa90afae3b57dd8ce8881ff72018`. Benchmark execution/tool source: `17b0a088e0f442a8dd5dc241d442b1694fb2e6c2`. Three randomized fresh repetitions per strategy, with separate per-strategy warmups, produced **108 timing rows** for one/two/four workers Ã— SMALL/MEDIUM/LARGE. A separate two-worker MEDIUM profiling group produced 12 rows. There were 160 actual nested Maven invocations and 368 nested JUnit workload cases including warmups/profiling; none is added to root-reactor test totals.

The comparison uses sequential execution, full duplication, manual shared isolation and TestBranch. Full duplication concurrently starts PostgreSQL/Kafka providers where feasible; dedicated Redis acquisition remains serial in the parent for parallel strategies. Every configuration preserves resource guards. Exact owned CIDs/anonymous volumes and unchanged artifact hashes were checked.

**Each worker executes one full workload; total work grows with worker count.** This is not fixed-suite strong scaling. Per worker, sizes use 5/25/100 Flyway migrations, 10/100/1000 PostgreSQL and Redis records, and 4/40/400 transactional Kafka messages. Actual Surefire JVMs execute Spring JDBC/Flyway and the assertions. The parent preallocates direct-provider leases. Coordinator HTTP acquisition, Maven core-extension discovery and the Spring environment adapter are outside this harness; independent typed full-stack consumers cover their functional behavior.

Median owner trial seconds, from provision through Maven workers and cleanup:

| Workers | Size | Sequential | Full duplication | Manual shared | TestBranch |
|---:|---|---:|---:|---:|---:|
| 1 | SMALL | 9.160 | 9.287 | 9.340 | 10.860 |
| 1 | MEDIUM | 12.033 | 12.128 | 12.121 | 14.043 |
| 1 | LARGE | 9.657 | 9.637 | 9.820 | 11.099 |
| 2 | SMALL | 13.249 | 14.605 | 12.319 | 14.001 |
| 2 | MEDIUM | 12.189 | 13.114 | 11.119 | 12.508 |
| 2 | LARGE | 18.215 | 19.779 | 16.128 | 18.243 |
| 4 | SMALL | 19.155 | 26.002 | 16.674 | 19.724 |
| 4 | MEDIUM | 19.564 | 26.107 | 16.840 | 19.178 |
| 4 | LARGE | 28.130 | 36.722 | 24.840 | 26.692 |

![Medians and observed ranges](figures/current-fork-comparison.svg)

TestBranch is slower than manual shared infrastructure in all nine measured groups and slower than the other strategies at one worker. Its isolation/identity/lifecycle checks have a measured cost within this harness. Three repetitions provide observed min/max ranges, not confidence intervals or universal performance estimates. Configurations used different runner VMs, so cross-configuration scaling is not a controlled causal comparison. [Derived statistics](evidence/current-fork-comparison.json), [timing rows](evidence/current-fork-timing.csv), [separate profile rows](evidence/current-fork-profiling.csv).

All three eight-worker benchmark configurations failed **before warmup** when free headroom fell below 14,495,514,624 bytes (13.5 GiB). No timing row exists for them, and the exact later free value was not recorded. Initial admission had passed; that does not identify why free headroom later changed. [The overall failed campaign](https://github.com/CuriousFixes/testBranch/actions/runs/48031159853) remains failed. Separately successful eight-fork functional consumers use a different workload and guard and cannot fill the benchmark gap.

Timing fields include Maven-reported build time, provisioning, cleanup, direct-driver connection, Spring initialization, fork admission and owner/test-worker CPU. Direct JDBC timing includes socket-incarnation checks; it is not pure network latency. Owner/test-worker CPU excludes the controlling Maven JVM. Sampled Docker maxima are provider memory, not total CI memory. Timing-only runs exclude intrusive profiling. No unsupported 0.85-second connection-overhead estimate is retained.

CodeQL found plaintext endpoint properties in this benchmark's owner-private worker packets. Qualification-only correction `4b0ade8` uses AES-256-GCM, fresh nonces, worker-bound authentication and a per-invocation environment key. The finding is not suppressed. Three envelope contracts and a separate 32-case actual-fork campaign passed; clean CodeQL is retained. The later transport campaign is not pooled into the original timings. [Before/after evidence](evidence/qualification-transport-corrections.json).

## Same-image genuine Petclinic comparison

Pinned upstream `67643c4137eb75bfeb177b427f8459c471bdcbd8`; exact preview.4 artifacts; qualification source `8530159a603911cd74219e8faeee85b6d41f76ca`. Both setups ran exactly `testFindAll` and `testOwnerDetails` using PostgreSQL image `sha256:c812c7125e75624fd1a829072f8b18771c616c7193993964471e62e042742a3a`. Each invocation used a clean application build; dependencies were warmed separately before three paired randomized timing repetitions. The added peer test is excluded only from this equivalent-work measurement and passed separately in functional qualification.

| Setup | Three timing runs, seconds | Median seconds |
|---|---|---:|
| Original | 20.876, 20.823, 21.011 | 20.876 |
| TestBranch | 22.373, 22.842, 23.365 | 22.842 |

TestBranch was slower in this bounded single-class comparison. Original private-server superuser access and adapted restricted-role access differ, so privilege-policy equivalence is not claimed. No multi-class external parallelism or universal adoption benefit is established. Two separate profile passes retain Java/Docker observations; they are excluded from the timing table. Working-set sums may double-count pages, private resident memory is platform-specific, CPU is last-observed, and separate sampled maxima are not a total peak. [All ten attempts including warmups](evidence/petclinic-paired-comparison.json) and [raw measurement rows](evidence/petclinic-paired-measurements.csv).

The first attempt failed its unchanged image-equivalence guard because a method-selector bug replaced the Compose override. No warmup timing was accepted; its owned process/CID were retained and exact cleanup was unverified. Correction `8530159` preserves the specific argument, retains proven ownership before equivalence rejection and waits for its owned Maven process within the original deadline. Three controls and the corrected live campaign passed. [Failed attempt and correction](evidence/petclinic-comparison-selector.json).

## Typed acquisition profiles and bounded reliability

Two current same-byte eight-fork consumers each passed 17 tests, exported 17 recordings/1,473 events and paired 17 client/server acquisitions. All exported phase outcomes completed. Per-phase queue, provider, JDBC, incarnation, server identity, manifest and response durations are [machine-readable](evidence/preview-4-eight-fork-phases.json). This measures those instrumented runs; it does not identify the cause of historical Windows timeouts. Current Linux four-fork repeats and Windows one/two-fork results are listed in [product qualification](PRODUCT_QUALIFICATION.md).

Candidate source [advanced CI](https://github.com/CuriousFixes/testBranch/actions/runs/48028119448) passed its configured models, mutation/concurrency/Redis and bounded-soak checks. Historical Windows/Linux 960-lifecycle soaks, two JCStress cases and TLC bounded-state counts remain pinned in the historical report. An earlier Linux attempt failed at release 646/960 with HTTP 503; its missing provider cause remains unresolved. A later qualification-only advanced run at `4b0ade8` failed before tests on Maven Central HTTP 429 for `maven-install-plugin:3.1.4`, while its bounded-soak job passed. It is not represented as an overall success.

The historical eight-worker LARGE experiment at `66a878d` measured fresh means **58.114s duplication / 13.990s TestBranch**, and sampled provider memory **3062.0 / 539.6 MiB**. It used one JVM, serial duplicated startup, three trials and earlier endpoint checks. The [raw historical report](evidence/advanced/scale-66/RESULTS.md) and all 576 historical rows remain unchanged. No current eight-worker speedup, bitwise build reproducibility, full fault matrix or formal implementation proof is claimed.
