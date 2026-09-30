# HyperRaft System Architecture

This directory is the Source of Truth for top-level deployment architecture, Data Plane / Control Plane boundaries, module relationships, and communication protocols.

Each file owns one architecture concern. Detailed Control Plane internals remain in `../control-plane/00-README.md`; end-to-end sequencing remains in `../flows/`.

| Order | Concern | Source of Truth |
|---:|---|---|
| 00 | Domain architecture, upstream/downstream, core and protocols | `00-Domain-Architecture.md` |
| 01 | Deployment and Data Plane | `01-Deployment-Data-Plane.md` |
| 02 | Client SDK | `02-Client-Architecture.md` |
| 03 | Control Plane boundary | `03-Control-Plane-Boundary.md` |
| 04 | Modules and responsibilities | `04-Module-Architecture.md` |
| 05 | Protocols and dependency rules | `05-Protocols-Dependencies.md` |

## Rules

- Architecture files define system/module boundaries, not thread ownership.
- Thread ownership belongs to `../08-thread-model/`.
- UML collaboration views belong to `../uml/`.
- End-to-end sequencing belongs to `../flows/`.
- Do not duplicate Control Plane internal layering here.
