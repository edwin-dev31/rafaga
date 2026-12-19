package com.rafaga.backend.common.application.tenant;

import java.util.function.Supplier;

/** Shared supplier for Hibernate's automatically enabled tenant filters across modules. */
public final class CurrentTenantIdSupplier implements Supplier<String> {
    @Override
    public String get() {
        return TenantContext.getCurrentTenantId();
    }
}
