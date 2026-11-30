package com.rafaga.backend.billing.application.port.out.email;

public interface BillingEmailSender {

    EmailSendResult send(BillingEmailMessage message);
}
