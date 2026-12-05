------------------------- MODULE ResourceLedger -------------------------
EXTENDS Naturals, Sequences, FiniteSets, TLC
CONSTANT N, Passes, DropFailedHandle, RepeatReleasedCleanup
VARIABLES count, state, handles, successes, pass, cursor, history, closed
vars == <<count, state, handles, successes, pass, cursor, history, closed>>
Indices == 1..N
Init == /\ count \in 0..N
        /\ state = [i \in Indices |-> IF i <= count THEN "held" ELSE "absent"]
        /\ handles = 1..count
        /\ successes = [i \in Indices |-> 0]
        /\ pass = 1 /\ cursor = count
        /\ history = [p \in 1..Passes |-> <<>>]
        /\ closed = FALSE

NeedsCleanup == state[cursor] # "released" \/ RepeatReleasedCleanup
Attempt(ok) ==
    /\ ~closed /\ cursor > 0 /\ NeedsCleanup
    /\ state' = [state EXCEPT ![cursor] = IF ok THEN "released" ELSE "ambiguous"]
    /\ handles' = IF ~ok /\ DropFailedHandle THEN handles \ {cursor} ELSE handles
    /\ successes' = IF ok THEN [successes EXCEPT ![cursor] = @ + 1] ELSE successes
    /\ history' = [history EXCEPT ![pass] = Append(@, cursor)]
    /\ cursor' = cursor - 1
    /\ UNCHANGED <<count, pass, closed>>
SkipReleased ==
    /\ ~closed /\ cursor > 0 /\ state[cursor] = "released" /\ ~RepeatReleasedCleanup
    /\ cursor' = cursor - 1
    /\ UNCHANGED <<count, state, handles, successes, pass, history, closed>>
Complete ==
    /\ ~closed /\ cursor = 0
    /\ \A i \in 1..count: state[i] = "released"
    /\ closed' = TRUE
    /\ UNCHANGED <<count, state, handles, successes, pass, cursor, history>>
Retry ==
    /\ ~closed /\ cursor = 0 /\ pass < Passes
    /\ \E i \in 1..count: state[i] # "released"
    /\ pass' = pass + 1 /\ cursor' = count
    /\ UNCHANGED <<count, state, handles, successes, history, closed>>
Next == Attempt(TRUE) \/ Attempt(FALSE) \/ SkipReleased \/ Complete \/ Retry
Spec == Init /\ [][Next]_vars
SuccessfulCloseOnce == \A i \in Indices: successes[i] <= 1
RetainFailedHandles == \A i \in 1..count: state[i] # "released" => i \in handles
ClosedOnlyAfterVerified == closed => \A i \in 1..count: state[i] = "released"
ReverseOrderPerPass == \A p \in 1..Passes:
    \A i,j \in 1..Len(history[p]): i < j => history[p][i] > history[p][j]
ReleasedNotRetried == \A i \in 1..count:
    successes[i] = 1 => state[i] = "released"
=============================================================================
