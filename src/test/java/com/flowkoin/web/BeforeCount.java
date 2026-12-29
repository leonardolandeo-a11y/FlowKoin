package com.flowkoin.web;

import org.hibernate.resource.jdbc.spi.StatementInspector;

import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

/** Runs an action, once, just before Hibernate executes a statement: the count of a page, by default. */
public class BeforeCount implements StatementInspector {

    private static final AtomicReference<Callable<?>> ACTION = new AtomicReference<>();
    private static volatile String fragment;

    static void run(Callable<?> action) {
        run("select count(", action);
    }

    static void run(String before, Callable<?> action) {
        fragment = before;
        ACTION.set(action);
    }

    @Override
    public String inspect(String sql) {
        if (ACTION.get() != null && sql.contains(fragment)) {
            Callable<?> action = ACTION.getAndSet(null);
            if (action != null) {
                // In another thread, so that it does not join this transaction.
                CompletableFuture.runAsync(() -> {
                    try {
                        action.call();
                    } catch (Exception exception) {
                        throw new IllegalStateException(exception);
                    }
                }).join();
            }
        }
        return sql;
    }
}
