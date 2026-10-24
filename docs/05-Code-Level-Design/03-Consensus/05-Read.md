# Read

`ReadIndexCoordinator` and its bounded batches consume the current effective
`GroupMembership` through a supplier. Each batch retains its exact configuration
for correlated acknowledgements. Configuration or leadership change invalidates
old confirmations; Stable uses voter majority and Joint requires both majorities.
Learners never satisfy ReadIndex quorum. Local apply must reach the confirmed
barrier before a linearizable query executes.

The former ReadIndexPolicy/LeadershipState API sketch is **Deprecated** and removed.
The implemented contract is owned by [ReadIndex Runtime](../08-Runtime/06-Read-Index.md),
with ordering in the [read flow](../../06-Core-Flows/08-Read-Flow.md).
