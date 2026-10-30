package io.hyperraft.benchmark.account;

import io.hyperraft.core.identity.GroupId;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Caller-driven account workload shared by native benchmark adapters.
 *
 * <p>Success means committed and applied. The caller owns admission, polling and
 * shutdown; implementations bound pending requests and never retry uncertain writes.
 */
public interface AccountLoadTarget extends AutoCloseable {
    List<GroupId> groups();

    CompletableFuture<AccountModel.Result> submit(
            GroupId group, AccountModel.Request request, Duration timeout);

    boolean poll();

    void verify(Duration timeout);

    @Override
    void close();
}
