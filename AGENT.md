# HyperRaft Agent Guide

Before modifying production code, read `docs/00-README.md` and the relevant Source of Truth.

## Permanent Principles
1. Design Before Code.
2. Single Responsibility applies to class, package, module, Agent and document.
3. One Concept, One Name.
4. Ownership First.
5. Separate Domain / Runtime / Adapter / Codec / Physical Representation.
6. Keep Core small and infrastructure-free.
7. Prefer composition; use patterns only for real responsibilities.
8. No speculative production code.
9. Avoid God Class / God Object and dumping-ground packages.
10. Runtime execution units follow the approved Agent model.
11. Correctness is non-negotiable.
12. Performance optimization must not destroy domain boundaries.
13. Keep public surface minimal.
14. Automate reusable architecture rules where practical.
15. One design fact has one Source of Truth.
16. Protocol capability does not imply a class.

## Forbidden
- NodeImpl / FSMCaller / Closure style God Class
- one thread/thread-pool per Group
- Manager / Helper / Utils / Common dumping grounds
- generic Context bags
- Lane / Loop / Processor / Worker as Agent synonyms
- generic Plan / Output / Action God objects
- physical Buffer/Layout leaking into Domain
- speculative abstractions
- compatibility garbage before 1.0 unless explicitly required

## Workflow
Read Design → Find Source of Truth → Implement → Architecture Check → Correctness Test → Review.

If design must change: STOP → update owning document → review → implement.
