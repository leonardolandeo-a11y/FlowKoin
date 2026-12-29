package com.flowkoin.web;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

final class BillRequests {

    private static final String INVALID = "contains an invalid character";

    private BillRequests() {}

    @Schema(name = "BillCreation")
    record Creation(
            @NotBlank @Size(max = 100) String name,
            @Size(max = 500) @Pattern(regexp = TransactionRequests.STORABLE, message = INVALID)
            @Schema(types = {"string", "null"}) String description,
            @NotNull @Positive @Digits(integer = 15, fraction = 4) BigDecimal totalAmount,
            @NotBlank String currency,
            @CalendarDate @Schema(types = {"string", "null"}) LocalDate dueDate
    ) {}

    // The optional values must be sent, even as null: forgetting one would clear it.
    @Schema(name = "BillDetails")
    record Details(
            @NotBlank @Size(max = 100) String name,
            @JsonProperty(required = true)
            @Size(max = 500) @Pattern(regexp = TransactionRequests.STORABLE, message = INVALID)
            @Schema(types = {"string", "null"}) String description,
            @JsonProperty(required = true)
            @CalendarDate @Schema(types = {"string", "null"}) LocalDate dueDate,
            @NotNull @Min(0) Long version
    ) {}

    @Schema(name = "BillTotalAmount")
    record TotalAmount(
            @NotNull @Positive @Digits(integer = 15, fraction = 4) BigDecimal totalAmount,
            @NotNull @Min(0) Long version
    ) {}

    @Schema(name = "BillCancellation")
    record Cancellation(@NotBlank @Size(max = 500) String reason, @NotNull @Min(0) Long version) {}

    @Schema(name = "BillPaymentRegistration")
    record Payment(
            @NotNull UUID accountId,
            @NotNull @Positive @Digits(integer = 15, fraction = 4) BigDecimal amount,
            @NotNull @CalendarDate LocalDate paymentDate
    ) {}
}
