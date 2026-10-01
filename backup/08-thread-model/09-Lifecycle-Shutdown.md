# Lifecycle and Shutdown

## Lifecycle

```mermaid
stateDiagram-v2
    [*] --> STARTING
    STARTING --> RECOVERING
    RECOVERING --> RUNNING
    RUNNING --> QUIESCING: graceful shutdown / drain
    QUIESCING --> RUNNING: transfer/barrier abort
    QUIESCING --> STOPPING: transfer complete + barrier established
    STOPPING --> STOPPED: agents/resources closed
    RUNNING --> FAILED: crash / kill -9
    QUIESCING --> FAILED: crash
    STOPPING --> FAILED: crash
    STOPPED --> [*]
```

## Graceful Leader Shutdown

```mermaid
flowchart LR
    Q["Enter QUIESCING"] --> I["Stop new business ingress"]
    I --> T["Choose healthy caught-up voter"]
    T --> C["Catch target up"]
    C --> X["Leadership Transfer"]
    X --> N["Confirm new Leader"]
    N --> B["Establish shutdown barrier"]
    B --> D["Complete required durability/apply through barrier"]
    D --> W["Stop Sink / Snapshot / Archive intake safely"]
    W --> S["Stop owner Agents in dependency order"]
    S --> T2["Close Transport"]
    T2 --> Z["Close Storage"]
```

If leadership transfer fails before timeout, graceful shutdown aborts by default unless force shutdown is explicitly requested.

## Crash / kill -9

No graceful transfer is possible after the Leader is gone. Remaining voters recover through failure detection + PreVote/Vote election.

## Snapshot During Shutdown

Shutdown does not force a new Snapshot. Existing Snapshot work must either complete safely or be cancelled without making an incomplete artifact recoverable.
StateAgent stops new capture admission, receives bounded terminal completions from SnapshotAgent/StorageAgent, closes every business `Snapshot` after its final consumer, then calls the Group's `StateMachine.close()` before stopping its owner thread. Failure cleanup follows the same owner and release order. No Agent waits synchronously on another Agent.

## Node Drain

Control Plane drain first transfers all local Leaders away, then waits for the Node to become safe for maintenance before shutdown/release.

## Shutdown Barrier

The barrier is an explicit per-Group progress boundary, not "drain every queue forever".

Once QUIESCING begins, new business Commands are rejected. The runtime waits only for required durability/commit/apply progress through the final accepted boundary.

Follower/Learner shutdown skips leadership transfer but still establishes the required local boundary before resources close.
