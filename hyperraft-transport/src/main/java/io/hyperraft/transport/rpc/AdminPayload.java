package io.hyperraft.transport.rpc;

/**
 * Versioned observations carried by governed Admin responses.
 *
 * <p>Payloads contain immutable evidence only. They do not authorize mutation
 * or replace the receiving protocol owner's precondition checks.
 */
public sealed interface AdminPayload permits AdminReplicaState, AdminCapabilities, AdminTransferPayload,
        AdminGovernancePayload {}
