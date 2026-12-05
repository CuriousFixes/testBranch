---------------------- MODULE CoordinatorOwnership ----------------------
EXTENDS Naturals, Sequences, FiniteSets, TLC
CONSTANTS Requests, Actors, Resources, NoOwner,
          AllowBadRelease, AllowLatePublish, AllowStaleReserve, DropFailedHandle
VARIABLES phase, caller, handles, cleaned, owner, used, closing,
          reservations, publications, badRelease, latePublish
vars == <<phase, caller, handles, cleaned, owner, used, closing,
          reservations, publications, badRelease, latePublish>>

Init == /\ phase = [q \in Requests |-> "unused"]
        /\ caller = [q \in Requests |-> NoOwner]
        /\ handles = [q \in Requests |-> <<>>]
        /\ cleaned = [q \in Requests |-> {}]
        /\ owner = [r \in Resources |-> NoOwner]
        /\ used = {}
        /\ closing = FALSE
        /\ reservations = [q \in Requests |-> 0]
        /\ publications = [q \in Requests |-> 0]
        /\ badRelease = FALSE /\ latePublish = FALSE

Reserve(q, a) ==
    /\ ~closing
    /\ (phase[q] = "unused" \/ (AllowStaleReserve /\ phase[q] \in {"released", "failed"}))
    /\ phase' = [phase EXCEPT ![q] = "reserved"]
    /\ caller' = [caller EXCEPT ![q] = a]
    /\ reservations' = [reservations EXCEPT ![q] = @ + 1]
    /\ UNCHANGED <<handles, cleaned, owner, used, closing, publications, badRelease, latePublish>>

Allocate(q, r) ==
    /\ phase[q] = "reserved" /\ Len(handles[q]) < 2 /\ r \notin used
    /\ handles' = [handles EXCEPT ![q] = Append(@, r)]
    /\ owner' = [owner EXCEPT ![r] = q]
    /\ used' = used \cup {r}
    /\ UNCHANGED <<phase, caller, cleaned, closing, reservations, publications, badRelease, latePublish>>

Publish(q) ==
    /\ phase[q] = "reserved" /\ Len(handles[q]) = 2
    /\ (~closing \/ AllowLatePublish)
    /\ phase' = [phase EXCEPT ![q] = "active"]
    /\ publications' = [publications EXCEPT ![q] = @ + 1]
    /\ latePublish' = (latePublish \/ closing)
    /\ UNCHANGED <<caller, handles, cleaned, owner, used, closing, reservations, badRelease>>

FailProvision(q) ==
    /\ phase[q] = "reserved"
    /\ phase' = [phase EXCEPT ![q] = "compensating"]
    /\ UNCHANGED <<caller, handles, cleaned, owner, used, closing,
                   reservations, publications, badRelease, latePublish>>

Release(q, a) ==
    /\ phase[q] = "active" /\ (a = caller[q] \/ AllowBadRelease)
    /\ phase' = [phase EXCEPT ![q] = "releasing"]
    /\ badRelease' = (badRelease \/ (a # caller[q]))
    /\ UNCHANGED <<caller, handles, cleaned, owner, used, closing,
                   reservations, publications, latePublish>>

Held(q) == {handles[q][i] : i \in 1..Len(handles[q])} \ cleaned[q]
Cleaning(q) == phase[q] \in {"compensating", "releasing"}
CleanupSuccess(q, r) ==
    /\ Cleaning(q) /\ r \in Held(q)
    /\ cleaned' = [cleaned EXCEPT ![q] = @ \cup {r}]
    /\ owner' = [owner EXCEPT ![r] = NoOwner]
    /\ UNCHANGED <<phase, caller, handles, used, closing, reservations,
                   publications, badRelease, latePublish>>

CleanupFailure(q, r) ==
    /\ Cleaning(q) /\ r \in Held(q)
    /\ handles' = IF DropFailedHandle
                   THEN [handles EXCEPT ![q] = SelectSeq(@, LAMBDA x: x # r)]
                   ELSE handles
    /\ UNCHANGED <<phase, caller, cleaned, owner, used, closing,
                   reservations, publications, badRelease, latePublish>>

Finish(q) ==
    /\ Cleaning(q) /\ Held(q) = {}
    /\ phase' = [phase EXCEPT ![q] = IF @ = "compensating" THEN "failed" ELSE "released"]
    /\ UNCHANGED <<caller, handles, cleaned, owner, used, closing,
                   reservations, publications, badRelease, latePublish>>

Shutdown == /\ ~closing /\ closing' = TRUE
            /\ UNCHANGED <<phase, caller, handles, cleaned, owner, used,
                           reservations, publications, badRelease, latePublish>>
ShutdownCleanup(q) ==
    /\ closing /\ phase[q] \in {"reserved", "active"}
    /\ phase' = [phase EXCEPT ![q] = IF @ = "reserved" THEN "compensating" ELSE "releasing"]
    /\ UNCHANGED <<caller, handles, cleaned, owner, used, closing,
                   reservations, publications, badRelease, latePublish>>

Next == (\E q \in Requests, a \in Actors: Reserve(q,a) \/ Release(q,a))
        \/ (\E q \in Requests, r \in Resources:
               Allocate(q,r) \/ CleanupSuccess(q,r) \/ CleanupFailure(q,r))
        \/ (\E q \in Requests: Publish(q) \/ FailProvision(q) \/ Finish(q) \/ ShutdownCleanup(q))
        \/ Shutdown
Spec == Init /\ [][Next]_vars

TypeOK == /\ phase \in [Requests -> {"unused", "reserved", "active", "compensating", "releasing", "released", "failed"}]
          /\ owner \in [Resources -> Requests \cup {NoOwner}]
          /\ \A q \in Requests: Len(handles[q]) <= 2
ExclusiveOwnership == \A q \in Requests: \A r \in Held(q): owner[r] = q
PreserveUnresolved == \A r \in Resources:
    owner[r] # NoOwner => r \in Held(owner[r])
SingleIdentity == \A q \in Requests: reservations[q] <= 1 /\ publications[q] <= 1
NoUnauthorizedRelease == ~badRelease
NoPublicationAfterShutdown == ~latePublish
NoPrematureRelease == \A q \in Requests: phase[q] \in {"released", "failed"} => Held(q) = {}
=============================================================================
