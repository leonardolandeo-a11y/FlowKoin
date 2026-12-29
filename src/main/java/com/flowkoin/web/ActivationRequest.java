package com.flowkoin.web;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/** Body of the deactivate and reactivate actions of any resource. */
record ActivationRequest(@NotNull @Min(0) Long version) {}
