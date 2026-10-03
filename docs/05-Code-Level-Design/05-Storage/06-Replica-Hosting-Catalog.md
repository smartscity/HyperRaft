# Node-local Replica hosting catalog

`FileReplicaHostingCatalog` owns durable local authorization to construct a
Group Replica. It is separate from Raft Membership, log, and Snapshot state.
On the first start it imports configured local Groups; subsequent starts use
the catalog so an obsolete configuration cannot resurrect a removed Replica.
The catalog stores each Group's active/tombstoned state, typed StateMachine
requirement, and bootstrap Membership seed. Replayed Raft state supersedes
that seed before protocol admission.

The version 1 `replica-hosting.data` image is located in the Node storage
directory. It begins with a four-byte magic, version, and record count. Each
sorted Group record contains its UTF-8 identifier, one-byte active and typed
flags, configuration index, and bounded Voter and Learner lists. A CRC32C
covers all preceding bytes. The whole image is limited to 8 MiB and 16,384
records. Invalid version, length, checksum, duplicate Group/Node, or missing
local Node fails startup explicitly. `AtomicStorageFile` writes and forces a
replacement image before publishing it in memory.

Creation persists active hosting before Replica assembly and recovery. Removal
requires stable Raft removal, or a trusted current Leader ReadIndex confirmation
when the former member cannot receive the final configuration. The lifecycle
owner first checks active Snapshot installation and accepted client work, then
forces a tombstone, stops and detaches the Replica, and purges its Group
directory. A crash after the tombstone leaves cleanup retryable. A later
explicit rehost purges any tombstoned storage before writing a new Learner
seed; that seed never directly changes actual Membership.

This catalog is a newly introduced persistent format. Existing deployments
without it are initialized from their configured local Groups once. Downgrade
to older binaries is unsupported after dynamic hosting because those binaries
do not understand tombstones.
