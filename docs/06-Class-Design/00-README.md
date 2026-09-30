# HyperRaft Class Design

This directory is the Source of Truth for approved class responsibilities and relationships.

| Order | Concern | Source of Truth |
|---:|---|---|
| 01 | Topology / Log / Discovery | `01-Core-Topology-Log.md` |
| 02 | State / Snapshot | `02-State-Snapshot.md` |
| 03 | Runtime Agents | `03-Runtime-Agents.md` |
| 04 | Sink classes | `04-Sink-Classes.md` |
| 05 | Infrastructure interfaces | `05-Infrastructure-Interfaces.md` |

Protocol capabilities remain in `../09-Raft-Protocol.md`. Field-level definitions remain in `../07-Data-Structures/`.

A class must not be invented in UML, Flow, or Thread Model before it is justified here.
