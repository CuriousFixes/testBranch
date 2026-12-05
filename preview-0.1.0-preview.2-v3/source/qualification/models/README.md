# Bounded ownership models

Run the upstream TLC 1.7.4 binary through `scripts/check-ownership-models.py`.
The runner verifies its SHA-256, explores both correct models, and requires six
deliberately weakened configurations to fail at their intended invariants.
Parser errors or an unrelated violation do not count as a successful negative control.

`CoordinatorOwnership` uses two request identities, two opaque capability-holder
labels, four one-shot physical resource identities, and at most two resources
per request. Labels abstract valid lease-token possession; they do not authenticate
operating-system processes or prove cryptographic/HTTP/filesystem security.
It models reservation, partial allocation, publication, compensation, release,
failed cleanup, tombstones and concurrent shutdown. In-flight physical work may
finish after shutdown, but successful late publication is forbidden. The model
does not include broker/database internals, network deadlines, executor queues,
provider ordering, crash recovery, or Java memory semantics.

`ResourceLedger` explores prefixes of a three-resource acquisition plan and two
cleanup passes. Failed entries retain handles, successful entries are skipped
on retry, and attempts within each pass descend through the ledger. The model
allows repeated failure but makes no eventual-progress/liveness claim beyond
the configured two-pass safety exploration.

Terminal states and perpetual cleanup failures are allowed; deadlock checking
and liveness claims are deliberately excluded. No refinement proof connects
these abstractions to the implementation. JCStress and actual fault tests are
separate implementation evidence.

The six negative controls cover wrong-holder release, late publication, stale
identity reuse, lost coordinator handles, lost ledger handles, and repeated
successful cleanup. These are mutations of the abstract models, not PIT Java
mutation results.
