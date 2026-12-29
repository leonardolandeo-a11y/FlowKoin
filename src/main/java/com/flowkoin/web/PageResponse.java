package com.flowkoin.web;

import org.springframework.data.domain.Page;

import java.util.List;
import java.util.function.Function;

/** One page of a collection. Spring's own Page has no stable JSON form. */
record PageResponse<T>(List<T> items, int page, int size, long totalElements, int totalPages) {

    // Keeps the offset, and so the rows PostgreSQL must skip, within reason.
    static final int MAX_PAGE = 10_000;
    static final int MAX_SIZE = 100;
    static final String DEFAULT_SIZE = "20";

    static <S, T> PageResponse<T> of(Page<S> page, Function<S, T> mapper) {
        return new PageResponse<>(
                page.getContent().stream().map(mapper).toList(),
                page.getNumber(), page.getSize(), page.getTotalElements(), page.getTotalPages()
        );
    }
}
