package io.hyperraft.control.placement;

/**
 * The reviewed first-version replica policy for every planned Group.
 *
 * <p>Counts are explicit input so later policies can be designed separately;
 * this MVP rejects any count other than three Voters and two Learners.
 */
public record PlacementPolicy(int voterCount, int learnerCount) {
    public static final PlacementPolicy DEFAULT = new PlacementPolicy(3, 2);

    public PlacementPolicy {
        if (voterCount != 3 || learnerCount != 2) {
            throw new IllegalArgumentException("Placement MVP requires 3 Voters and 2 Learners");
        }
    }

    public int replicaCount() {
        return voterCount + learnerCount;
    }
}
