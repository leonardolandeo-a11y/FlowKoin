package com.flowkoin.web;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverter;
import io.swagger.v3.core.converter.ModelConverterContext;
import io.swagger.v3.oas.models.media.NumberSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import jakarta.validation.constraints.Positive;
import tools.jackson.databind.JavaType;

import java.lang.annotation.Annotation;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;

/**
 * Describes amounts, which would otherwise be plain numbers. Only the document
 * uses it: Jackson reads and writes amounts exactly as without it.
 */
class MoneySchema implements ModelConverter {

    @Override
    public Schema<?> resolve(
            AnnotatedType type,
            ModelConverterContext context,
            Iterator<ModelConverter> chain
    ) {
        if (!isMoney(type)) {
            return chain.hasNext() ? chain.next().resolve(type, context, chain) : null;
        }

        // Only responses carry it.
        if (annotation(type, JsonFormat.class) != null) {
            return new StringSchema().pattern("^-?[0-9]+\\.[0-9]{4}$").example("1250.5000")
                    .description("Decimal string with four decimals.");
        }

        boolean positive = annotation(type, Positive.class) != null;
        Schema<?> number = positive
                ? new NumberSchema().exclusiveMinimumValue(BigDecimal.ZERO)
                : new NumberSchema().minimum(BigDecimal.ZERO);

        return new Schema<>()
                .oneOf(List.of(
                        new StringSchema().pattern("^[0-9]{1,15}(\\.[0-9]{1,4})?$").example("1250.50"),
                        number))
                .description((positive ? "Greater than zero. " : "Zero or more. ")
                        + "Prefer a decimal string. A JSON number is accepted too, but many clients "
                        + "round it. Up to 15 integer digits and 4 decimals; more are rejected, not rounded.");
    }

    private static boolean isMoney(AnnotatedType type) {
        return type.getType() == BigDecimal.class
                || type.getType() instanceof JavaType java && java.hasRawClass(BigDecimal.class);
    }

    private static <A extends Annotation> A annotation(AnnotatedType type, Class<A> wanted) {
        return type.getCtxAnnotations() == null ? null : Arrays.stream(type.getCtxAnnotations())
                .filter(wanted::isInstance).map(wanted::cast).findFirst().orElse(null);
    }
}
