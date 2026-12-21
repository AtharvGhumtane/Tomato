package com.tomato.dispatch.application;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class SearchWorker {

    private final DispatchService dispatchService;

    public SearchWorker(DispatchService dispatchService) {
        this.dispatchService = dispatchService;
    }

    @Scheduled(fixedDelayString = "${DISPATCH_SEARCH_POLL_MS:1000}")
    public void pollSearchingJobs() {
        List<String> claimed = dispatchService.claimDueSearchingJobs(20);
        if (claimed == null) {
            return;
        }
        for (String orderId : claimed) {
            dispatchService.tryCreateOffer(orderId);
        }
    }
}
