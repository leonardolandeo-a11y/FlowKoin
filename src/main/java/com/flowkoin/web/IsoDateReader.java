package com.flowkoin.web;

import org.springframework.boot.jackson.JacksonComponent;
import org.springframework.core.convert.converter.Converter;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.regex.Pattern;

/**
 * Reads every date of the API, in bodies and in parameters: only yyyy-MM-dd.
 * Jackson would also take arrays, day counts and surrounding spaces, and Spring
 * would read an empty parameter as a missing one.
 */
@JacksonComponent
class IsoDateReader extends ValueDeserializer<LocalDate> implements Converter<String, LocalDate> {

    private static final Pattern FORMAT = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");

    @Override
    public LocalDate convert(String text) {
        if (!FORMAT.matcher(text).matches()) {
            throw new DateTimeException("Expected yyyy-MM-dd");
        }
        // Also rejects days that do not exist, such as February 30.
        return LocalDate.parse(text);
    }

    @Override
    public LocalDate deserialize(JsonParser parser, DeserializationContext context) {

        if (!parser.hasToken(JsonToken.VALUE_STRING)) {
            return (LocalDate) context.handleUnexpectedToken(LocalDate.class, parser);
        }

        try {
            return convert(parser.getString());
        } catch (DateTimeException exception) {
            throw context.weirdStringException(
                    parser.getString(), LocalDate.class, "Expected yyyy-MM-dd");
        }
    }
}
