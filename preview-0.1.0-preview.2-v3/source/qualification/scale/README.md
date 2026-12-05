# Opt-in scale comparison

This standalone qualification harness extends the earlier small two-worker
experiment without changing its source or raw results. It compiles separately;
execution results must be taken from inspected runs, not this description.

It compares sequential execution, per-worker PostgreSQL/Kafka duplication,
manual sharing with isolated databases/topics/dedicated Redis, and TestBranch.
All use the same exact locally built image IDs, retained with each CSV.
Worker counts 1..16 are accepted only when measured free host memory exceeds
one GiB per duplicated worker plus two GiB for the controlling JVM/headroom.
The Docker engine's capacity must meet the same conservative bound; host free
memory is checked again before each owner. This is a planning guard, not a proof
of capacity, and does not measure swapping or impose a live per-container cap.
The standard public runner may therefore reject 16; a rejected case is not a
pass. Only one strategy's infrastructure remains live at a time. Each trial
constructs an independent owner; warm trials first exercise and release their
own warmup workers outside the measurement interval.

SMALL/MEDIUM/LARGE use 5/25/100 actual Flyway SQL migrations, 10/100/1000
database/Redis records, and 4/40/400 transactional Kafka messages per worker.
The migration histories are generated synthetic schema evolution and indexed
columns with seed data, not an assertion of representative production histories.
Each worker starts a complete minimal Spring Boot JDBC/Flyway context, validates
its history/seed, performs commit/read workloads, and closes that context.
This is a synthetic Spring application, distinct from the three external
application tests. It is not a four-strategy benchmark of Petclinic/JHipster.
It calls provider managers directly and excludes coordinator HTTP/manifests,
Maven extension discovery, environment adapters and actual fork overhead.

The harness configures one plain Logback backend at JVM startup and disables
Boot's per-context logging-system configuration with its documented `none`
system-property setting. This avoids the observed concurrent global logging
reinitialization failure; it does not serialize context creation. Logging setup
is identical for all strategies and differs from separate worker JVM startup.
[Boot logging control](https://docs.spring.io/spring-boot/3.5/reference/features/logging.html),
[Logback configuration](https://logback.qos.ch/manual/configuration.html).

TestBranch migrates its owned baseline before cloning; other strategies migrate
each fresh worker database. Fresh totals include baseline/infrastructure setup.
Warm totals exclude owner setup/warmup and final owner teardown but include
worker acquisition, workload/context creation and worker cleanup. CPU is sampled
at the same measured end boundary. Infrastructure teardown still executes and
every historical owned container ID is checked absent. Acquisition currently
remains serial; concurrent worker workloads do not imply concurrent provisioning.
Server/broker startup is serial too, including the duplicated strategy. This
does not measure independent forks starting their containers concurrently.

Run `Scale qualification` manually with the desired JSON worker/size lists.
Full mode runs at least three timing trials and three separate resource trials
for each fresh/warm strategy combination, using deterministic randomized
strategy order. Defaults cover 1/2/4/8 workers and all three sizes, with two
independent runners active at most. Smoke mode explicitly labels one-trial rows
and records a sanitized JFR profile; it cannot establish a crossover point.
Do not overwrite a prior CSV. Preserve failed rows, preflight failures, logs,
incomplete matrices and raw artifacts.

Repetitions recreate owners inside one controlling JVM; they are not independent
JVM/process replicates. Workers are threads with separate Spring contexts,
not Maven forks. Fresh modes precede warm modes, so JIT/cache history is shared.
Sequential strategy provisions all worker resources before executing workloads
in sequence. Three repetitions support exploratory comparisons only. Common
Testcontainers/Ryuk overhead is outside tracked provider-container counts.

Docker samples start before fresh owner construction. Memory/CPU are observed,
not true peaks; extremely short container phases may escape the sampler.
Explicit samples block and their overhead is recorded. Periodic sampling adds
observer cost, so timing and resource passes are separate. Failures in resource
collection fail qualification. No speedup threshold or arbitrary retry is used.
Every active sampling snapshot requires successful Docker exit status and all
expected full container IDs. The sampler stops before teardown, avoiding a race
with legitimate container removal. Cleanup memory/CPU peaks are not sampled;
cleanup wall time is still measured. Aggregate sample rows are retained beside
the summary CSV. Unmeasured warmup failure closes its owner, retains a failure
row and aborts; missing or failed trials cannot pass the CSV validator.
Default Kafka heaps/images and normal provider behavior are retained. Spring
and client startup remain part of workload time. Synthetic scope and a small
number of independent trials constrain conclusions.

After downloading every artifact from a full run, use
`python scripts/summarize-scale-matrix.py <artifact-directory> <summary.json> --run <run-id> --commit <source-sha>`.
This revalidates every expected timing/resource trial and raw sample before
writing descriptive means, sample standard deviations, medians and ranges.
It fails on missing/failed trials and does not pool smoke or earlier failed
attempts. Validation also requires finite nonnegative timing/CPU values and
the complete expected provider-container peak (3 sequential, 3 per duplicated
worker, or workers + 2 with sharing), checked against raw observations.
Sample standard deviation describes these owner repetitions in one
JVM; it is not an independent-process confidence interval or evidence of a
general crossover. Preserve raw CSVs and environment identities with the report.

For optional standalone plots, install `qualification/scale/plotting/requirements.txt`
in a separate Python environment, then run
`python scripts/plot-scale-results.py <validated-summary.json> <plot-directory>`.
Timing error bars are sample standard deviations, not confidence intervals.
Memory plots show observed maxima across the separate resource trials and
exclude JVM/daemon/Ryuk memory and unsampled cleanup peaks. Exported PNG/SVG
hashes, plotting version and source-summary hash are retained. Evidence text
uses LF across checkouts to preserve recorded CSV/SVG byte identities.
