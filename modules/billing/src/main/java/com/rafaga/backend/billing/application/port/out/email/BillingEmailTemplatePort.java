package com.rafaga.backend.billing.application.port.out.email;

public interface BillingEmailTemplatePort {

    BillingEmailMessage render(EmailTemplateInput input);
}
