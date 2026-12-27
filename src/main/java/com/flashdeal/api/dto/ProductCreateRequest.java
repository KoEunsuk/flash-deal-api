package com.flashdeal.api.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

public record ProductCreateRequest(
        @NotBlank String name,
        @Min(0) int price,
        @Min(0) int stockQuantity
) {}