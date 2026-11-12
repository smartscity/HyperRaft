# Final native reducer qualification

PASS: six fresh native fixture populations and the existing H/J delivery/startup qualification.
This is offline fixed-operation correctness evidence, not a timed Benchmark.

- [Gate and exact source hashes](gate.json)
- [Six fixture identities and raw-input hashes](native-reducer-qualification.json)
- [Replay command source](replay.py) and [output](replay.log)
- [Delivery/startup output](delivery-startup.log)

The HyperRaft 128-request fixture includes 7 requests whose Apply began before
their own owner callback. Both steady consumers retain identical schema-2
interpretations, original clocks and signed offsets. Cold parent 12 closes exactly;
full parents 10/11 are unchanged. The original 1–12 measurements remain intact.

Complete cold atomic outputs are stored as lossless `*-cold-atomic.json.gz`;
parent summaries and the normal 128-request observations remain plain JSON.
No parser/source implementation changed during this replay.
