# Bounded Maven-fork comparison

This opt-in qualification module compares sequential execution, concurrent full PostgreSQL/Kafka
duplication, manual shared infrastructure and TestBranch using the same assertions, generated
5/25/100 Flyway migrations and exact locally built provider images. Each independent warmup or trial
executes actual Surefire JVMs, one class per worker. Full duplication starts all PostgreSQL and Kafka
containers concurrently; dedicated Redis acquisition remains sequential in the parent, equally for
the parallel strategies. Sequential tests share/reset one Redis and run one JVM at a time.

The parent preallocates each worker's isolated endpoints. The worker starts its own Spring JDBC/Flyway
context and executes the existing scale harness's PostgreSQL, Redis and transactional Kafka assertions.
This measures actual Maven/JVM overhead with direct provider allocation. It excludes coordinator HTTP
acquisition, Maven extension discovery and Spring's TestBranch environment adapter. Fork admission wait
is measured separately; it is not coordinator queue time. Use the independent versioned consumer's
separate typed phase recording for coordinator phases. No absent phase is assigned a zero duration.

Three randomized fresh-infrastructure repetitions per strategy follow four separate explicit warmups.
Timing-only runs and the separate MEDIUM/two-worker Docker profiling entry must not be pooled.
Worker reports retain process identity, admission wait, Spring initialization, direct JDBC connection,
workload and CPU measurements. Parent CSV CPU covers the owner JVM; it is not total Java CPU. Docker
maxima are sampled observations and exclude unobserved peaks. This is a synthetic comparison; the
separate upstream adoption selections are functional evidence, not equivalent performance workloads.

Host and Docker planning bounds retain one GiB per worker plus two GiB, and additionally reserve 384
MiB per requested fork plus 512 MiB for Maven. Every new owner is guarded. Resource-blocked attempts,
failed workloads, original logs, XML and exact container/volume witnesses must remain retained. Cleanup
checks exact immutable identities on the same daemon; a failed check aborts further trials. No orphan
deletion is inferred from resource names or elapsed time. Worker endpoint files are AES-256-GCM encrypted with a fresh nonce and worker-name authentication. The ephemeral key is inherited only through the live Maven/worker environment; it is never a command-line argument, system property or retained file. This does not isolate hostile code running as the same OS account. Private endpoint files are excluded from the
Actions artifact.

`scripts/run-fork-benchmark.py --preview PATH --destination .audit/NEW --workers 2 --size MEDIUM`
validates a completed preview bundle before installing only its 33 intended files into an isolated
repository. Third-party cache paths exclude every `io/curiousfixes` entry. The manually dispatched
`fork-benchmark.yml` workflow runs 1/2/4/8 workers only when guards admit them. These instructions and
the harness are implementation, not evidence of successful measurements.

The initial comparison at qualification commit `17b0a08` retained owner-private plaintext endpoint
properties. CodeQL reported that storage path; the failed scan remains retained. Encryption corrects
the transport instead of suppressing the finding. Existing measurements stay labeled with their
original qualification commit. The targeted transport-verification workflow reruns only MEDIUM/two
workers, separately from those timing results; it does not repeat all 108 successful timing trials.
