package io.hyperraft.core.leadership;

/**
 * Separates a requested target transfer from an explicit recovery election.
 */
public enum TransferPurpose {
    TRANSFER,
    REVALIDATE_TERM
}
