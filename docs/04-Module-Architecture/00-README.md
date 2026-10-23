# 04. HyperRaft Module Architecture

## Purpose

This directory defines HyperRaft module boundaries, ownership, and dependency direction.

It is the starting point for module-by-module detailed design.

## Modules

```text
04-Module-Architecture/
├── 00-README.md
├── 01-Tools.md
├── 02-Core.md
├── 03-Consensus.md
├── 04-Replication.md
├── 05-Storage.md
├── 06-Transport.md
├── 07-Transport-Aeron.md
├── 08-Runtime.md
├── 09-Client.md
├── 10-Server.md
├── 11-Observability.md
├── 12-Control-Plane.md
├── 13-Package-Map.md
├── 14-Discovery.md
├── 15-Spring-Boot-Starter.md
├── 16-Membership-Ownership.md
├── 17-Control-App.md
└── 18-MGT.md
```

## Dependency Direction

Canonical module dependencies are defined in [13-Package-Map.md](13-Package-Map.md).
Implemented Learner and Dynamic Membership behavior uses the ownership revision
in [16-Membership-Ownership.md](16-Membership-Ownership.md).


## Module Design Template

Each module document should eventually define:

1. Responsibility
2. Boundary
3. Owned domain objects
4. Public types
5. Internal types
6. Object relationships
7. State / lifecycle
8. Invariants
9. Allowed dependencies
10. Forbidden dependencies
11. Failure boundary
12. Persistence ownership
13. UML
14. Code-ready checklist


## Package Boundary

The canonical Java package map is defined in [13-Package-Map.md](13-Package-Map.md). Code-Level Design must follow that map unless this module architecture is explicitly revised first.

Architecture Freeze was explicitly approved on 2026-10-23 for code baseline
`f346f0e`. The [freeze record](../engineering/v1.0-Architecture-Freeze-Review.md)
owns the approved scope, compatibility commitments and change-control rules.
Future designs in this directory do not become implemented or frozen merely
by being documented here.
