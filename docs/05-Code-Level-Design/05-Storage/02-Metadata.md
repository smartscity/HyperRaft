# Metadata

Election metadata and log metadata have separate durability owners.

`ElectionMetadataStorage` persists `ElectionMetadata(currentTerm, votedFor)`
with a versioned checksummed `ElectionMetadataCodec` and atomic replacement.
Term or vote changes become visible to peers only after the replacement is
durable. Recovery rejects corruption and an election term below the last log
term.

`DurableLogMetadata` is private to `FileLogStorage`. It represents the retained Snapshot boundary, accepted last index, and committed
index. `LogMetadataJournal` publishes those values through its versioned, bounded,
synchronously forced journal; atomic replacement is reserved for checkpoints and
the v2 migration guard. Its
format and update order are defined only in the [Segmented Log Format](07-Segmented-Log-Format.md).
The committed index is explicit and never inferred from the last index.
