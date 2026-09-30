# AppendEntriesResponse

| Field | Type | Required | Description |
|---|---|---|---|
| `term` | `long` | Yes | Responder term |
| `success` | `boolean` | Yes | Whether prefix match/append succeeded |
| `matchIndex` | `long` | Yes on success | Highest index durably acknowledged by Follower |
| `conflictIndex` | `long` | No | Backtracking hint |
| `conflictTerm` | `long` | No | Backtracking hint |
