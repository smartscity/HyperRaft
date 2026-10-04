# Metadata

Election metadata and log metadata have separate durability owners.

`ElectionMetadataStorage` persists `ElectionMetadata(currentTerm, votedFor)`
with a versioned checksummed `ElectionMetadataCodec` and atomic replacement.
Term or vote changes become visible to peers only after the replacement is
durable. Recovery rejects corruption and an election term below the last log
term.

`DurableLogMetadata` is private to `FileLogStorage`. It atomically publishes
the retained Snapshot boundary, accepted last index, and committed index. Its
format and update order are defined only in the [Segmented Log Format](07-Segmented-Log-Format.md).
The committed index is explicit and never inferred from the last index.
