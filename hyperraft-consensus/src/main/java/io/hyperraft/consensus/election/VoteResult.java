package io.hyperraft.consensus.election;

public record VoteResult(long term, boolean granted) {
    public VoteResult {
        if (term < 0) {
            throw new IllegalArgumentException("term");
        }
    }
}
