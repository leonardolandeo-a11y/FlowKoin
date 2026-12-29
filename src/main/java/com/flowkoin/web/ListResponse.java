package com.flowkoin.web;

import java.util.List;
import java.util.function.Function;

/** A complete collection. An object, so that fields can be added later. */
record ListResponse<T>(List<T> items) {

    static <S, T> ListResponse<T> of(List<S> source, Function<S, T> mapper) {
        return new ListResponse<>(source.stream().map(mapper).toList());
    }
}
