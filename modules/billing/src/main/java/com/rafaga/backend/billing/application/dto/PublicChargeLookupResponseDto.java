package com.rafaga.backend.billing.application.dto;

import java.util.List;

public record PublicChargeLookupResponseDto(List<PublicChargeLookupItemDto> charges) {
}
