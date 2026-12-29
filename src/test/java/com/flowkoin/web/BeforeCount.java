package com.flowkoin.web;

import org.hibernate.resource.jdbc.spi.StatementInspector;

import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

/** Runs an action, once, just before Hibernate counts the rows of a page. */
public class BeforeCount implements StatementInspector {

    private static final AtomicReference<Callable<?>> ACTION = new AtomicReference<>();

    static void run(Callable<?> action) {
        ACTION.set(action);
    }

    @Override
    public String inspect(String sql) {
        if (sql.startsWith("select count(")) {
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
