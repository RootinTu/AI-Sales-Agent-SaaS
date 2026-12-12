package com.yourcompany.salesagent.commercial.api;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

public final class CatalogRequests {
    private CatalogRequests() {}
    public record Product(@Size(max=40) String sku,
        @NotBlank @Size(max=200) String name, @NotBlank @Size(max=30) String unit,
        @NotNull @DecimalMin("0.01") @DecimalMax("999999999.99") @Digits(integer=9,fraction=2) BigDecimal listPrice,
        @NotNull @DecimalMin("0") @DecimalMax("100") @Digits(integer=3,fraction=2) BigDecimal taxRate,
        boolean active, @NotNull @Size(max=2000) String description, @Min(0) Long version) {}
    public record ProductCodeRule(
        boolean enabled,
        @NotBlank @Pattern(regexp="[A-Za-z0-9_-]{1,16}") String prefix,
        @NotBlank @Pattern(regexp="NONE|YYYY|YYYYMM|YYYYMMDD") String dateFormat,
        @NotNull @Pattern(regexp="|[-_.]") String separator,
        @Min(2) @Max(8) int sequenceLength,
        @Min(1) @Max(99999999) long nextSequence,
        boolean allowManualOverride) {}
    public record ProductUnit(
        @NotBlank @Pattern(regexp="[A-Za-z0-9_-]{1,30}") String code,
        @NotBlank @Size(max=30) String name,
        @NotNull @Size(max=16) String symbol,
        @Min(0) @Max(9999) int sortOrder,
        boolean isDefault,
        boolean active) {}
    public record PriceEntry(@NotNull UUID productId,
        @NotNull @DecimalMin("0.01") @DecimalMax("999999999.99") @Digits(integer=9,fraction=2) BigDecimal unitPrice) {}
    public record PriceBook(@NotBlank @Size(max=200) String name, @NotNull LocalDate validFrom,
        @NotNull LocalDate validUntil, boolean active,
        @NotNull @Size(min=1,max=1000) List<@NotNull @Valid PriceEntry> entries, @Min(0) Long version) {}
}
