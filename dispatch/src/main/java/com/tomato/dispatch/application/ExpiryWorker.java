package com.tomato.dispatch.application;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class ExpiryWorker {

    private final DispatchService dispatchService;

    public ExpiryWorker(DispatchService dispatchService) {
        this.dispatchService = dispatchService;
    }

    @Scheduled(fixedDelayString = "${DISPATCH_EXPIRY_POLL_MS:1000}")
    public void expireOffers() {
        dispatchService.expireDueOffers();
    }
}
