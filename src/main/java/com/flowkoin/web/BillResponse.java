package com.flowkoin.web;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.flowkoin.model.billing.Bill;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

record BillResponse(
        UUID id,
        String name,
        @Schema(types = {"string", "null"}) String description,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal totalAmount,
        String currency,
        @Schema(types = {"string", "null"}) LocalDate dueDate,
        Instant createdAt,
        @Schema(types = {"string", "null"}) Instant cancelledAt,
        @Schema(types = {"string", "null"}) String cancellationReason,
        Long version
) {

    static BillResponse from(Bill bill) {
        return new BillResponse(
                bill.getId(), bill.getName(), bill.getDescription(), bill.getTotalAmount(),
                bill.getCurrency(), bill.getDueDate(), bill.getCreatedAt(),
                bill.getCancelledAt(), bill.getCancellationReason(), bill.getVersion()
        );
    }
}
