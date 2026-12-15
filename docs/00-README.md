# HyperRaft design navigation

This index describes the current local implementation and identifies its
owning documents. It does not declare an architecture freeze or a release.
Repository instructions and the engineering constitution still govern work;
a design sketch alone is not permission to implement a future capability.

| Question | Owning documents |
| --- | --- |
| System goals and domain vocabulary | [System architecture](01-System-Architecture/) and [Domain model](02-Domain-Model/) |
| External configuration | [Configuration](03-Configuration/00-README.md) |
| Current module dependencies | [Package Map](04-Module-Architecture/13-Package-Map.md) |
| Business command/query and StateMachine contracts | [Command/Query](05-Code-Level-Design/02-Core/04-Command-Query.md), [State](05-Code-Level-Design/02-Core/06-State.md) |
| Current Client and Server APIs | [Client](05-Code-Level-Design/09-Client/01-Client.md), [Server](05-Code-Level-Design/10-Server/01-Server.md) |
| Peer SPI and current wire codecs | [Peer SPI](05-Code-Level-Design/06-Transport/01-SPI.md), [RPC/codec design](05-Code-Level-Design/06-Transport/03-Message-Codec-Handler.md) |
| Business Codec alternatives and SBE evaluation | [Codec configuration](03-Configuration/12-Application-Codec.md), [SBE application codecs](05-Code-Level-Design/06-Transport/04-SBE-Application-Codecs.md), [Codec comparison and SBE design](engineering/Codec-Alternatives-and-SBE-Design.md) |
| Ordering, completion and failures | [Core flows](06-Core-Flows/00-README.md) |
| Replication cost and commit durability | [Payload copies](engineering/Replication-Encoding-2026-12-15.md), [polling and CPU](engineering/Write-CPU-2026-12-15.md), [commit carry](engineering/Commit-Carry-2026-12-15.md), [local comparison](benchmark/analysis/2026-12-15-replication-cost/final-report.en.md), [中文报告](benchmark/analysis/2026-12-15-replication-cost/final-report.zh-CN.md) |
| Committed reads and replication | [Design and validation](engineering/Apply-Read-2026-12-14.md), [peer encoding](engineering/Peer-Fanout-2026-12-14.md), [paired ACKs](engineering/Paired-Acks-2026-12-14.md), [individual and combined results](benchmark/analysis/2026-12-15-write-ablation/final-report.en.md), [中文报告](benchmark/analysis/2026-12-15-write-ablation/final-report.zh-CN.md) |
| Bounded write lookahead, commit sharing and worker wakeups | [Design and verification](engineering/Write-Lookahead-2026-12-13.md), [matched comparison](benchmark/analysis/2026-12-13-write-lookahead/final-report.en.md), [中文报告](benchmark/analysis/2026-12-13-write-lookahead/final-report.zh-CN.md) |
| Write scheduling and idle polling | [Design and verification](engineering/Write-Tuning-2026-12-13.md), [matched comparison](benchmark/analysis/2026-12-13-adaptive-ack/final-report.en.md), [中文报告](benchmark/analysis/2026-12-13-adaptive-ack/final-report.zh-CN.md), [first trial](benchmark/analysis/2026-12-13-adaptive-first/final-report.en.md) |
| Write pipeline and independent commits | [Design and verification](engineering/Write-Pipeline-2026-12-13.md), [matched comparison](benchmark/analysis/2026-12-13-write-pipeline/final-report.en.md), [中文报告](benchmark/analysis/2026-12-13-write-pipeline/final-report.zh-CN.md), [rejected first trial](benchmark/analysis/2026-12-13-pipeline-first/final-report.en.md) |
| Write publication and safe restart | [Design and checks](engineering/Write-Publication-2026-12-13.md), [replica drain](engineering/Replica-Drain-2026-12-13.md), [v2 storage experiment](05-Code-Level-Design/05-Storage/08-Publication-Journal.md), [matched comparison](benchmark/analysis/2026-12-13-publication-journal/final-report.en.md), [中文报告](benchmark/analysis/2026-12-13-publication-journal/final-report.zh-CN.md) |
| Write-path fixes and performance against JRaft | [Repairs and verification](engineering/Write-Path-Correctness-2026-12-13.md), [comparison guide](benchmark/JRAFT-COMPARISON.md), [short run](benchmark/analysis/2026-12-13-write-smoke/final-report.en.md), [中文报告](benchmark/analysis/2026-12-13-write-smoke/final-report.zh-CN.md) |
| Ordered write publication and its limits | [Design and verification](engineering/Ordered-Write-Pipeline-2026-12-13.md), [default scheduling](benchmark/analysis/2026-12-13-ordered-write-default/final-report.en.md), [默认路径](benchmark/analysis/2026-12-13-ordered-write-default/final-report.zh-CN.md), [experimental results](benchmark/analysis/2026-12-13-ordered-write-pipeline/final-report.en.md), [实验结果](benchmark/analysis/2026-12-13-ordered-write-pipeline/final-report.zh-CN.md) |
| Observability boundaries and approved exceptions | [Observability acceptance](observability/07-Acceptance-Status.md) |
| Group creation and cross-Cluster migration design (NEEDS_REVIEW) | [Lifecycle review and decisions](05-Code-Level-Design/12-Control-Plane/07-Deferred-Lifecycle-Contracts.md) |
| Future multi-AZ / Region protection and development order (R3 IN_REVIEW) | [Multi-AZ architecture](01-System-Architecture/10-Multi-AZ-And-DR.md), [Topology vocabulary](02-Domain-Model/06-Topology-And-Protection.md), [Capability review queue](05-Code-Level-Design/12-Control-Plane/14-Capability-Review-Queue.md) |
| Current architecture review and executed acceptance | [Mainline review](engineering/v1.0-Architecture-Review.md), [Closeout acceptance](engineering/v1.0-Acceptance-2026-10-17.md), [Gate results](testing/gate-results.md) |
| Earlier reconciliation and continuation evidence | [Alignment report](engineering/Documentation-Alignment-2026-10-15.md), [Local continuation](engineering/Local-Continuation-2026-10-15.md) |

The current Client returns typed business results directly. It does not use
the older receipt-only API or the proposed generic ConnectionManager/RpcClient
architecture. Sink runtime and generic client routing/Group-move diagrams
remain future designs. Current sections take precedence over explicitly
retained earlier text in the same document. Historical acceptance counts and
branch reviews apply to their recorded source baselines, not automatically to
this working tree. Benchmark remains outside the normal build.
