package com.tomato.dispatch.application;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class SearchWorker {

    private static final int BATCH_SIZE = 50;
    private final DispatchService dispatchService;

    public SearchWorker(DispatchService dispatchService) {
        this.dispatchService = dispatchService;
    }

    @Scheduled(fixedDelayString = "${DISPATCH_SEARCH_POLL_MS:500}")
    public void pollSearchingJobs() {
        for (int round = 0; round < 5; round++) {
            List<String> claimed = dispatchService.claimDueSearchingJobs(BATCH_SIZE);
            if (claimed == null || claimed.isEmpty()) {
                return;
            }
            for (String orderId : claimed) {
                dispatchService.tryCreateOffer(orderId);
            }
            if (claimed.size() < BATCH_SIZE) {
                return;
            }
        }
    }
}
