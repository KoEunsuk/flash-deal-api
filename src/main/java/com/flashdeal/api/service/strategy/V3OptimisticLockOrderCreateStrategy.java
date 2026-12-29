package com.flashdeal.api.service.strategy;

import com.flashdeal.api.dto.OrderCreateRequest;
import com.flashdeal.api.dto.OrderResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;

import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;

@Service
@RequiredArgsConstructor
public class V3OptimisticLockOrderCreateStrategy implements OrderCreateStrategy {

    private static final int MAX_RETRIES = 100;
    private static final long MIN_BACKOFF_MS = 5L;
    private static final long MAX_BACKOFF_MS = 25L;

    private final V3OptimisticLockOrderCreateWorker worker;
    private final AtomicLong totalRetryCount = new AtomicLong();

    @Override
    public String getStrategy() {
        return "v3";
    }

    @Override
    public OrderResponse createOrder(OrderCreateRequest request) {
        int attempt = 0;
        while (true) {
            try {
                return worker.createOrderOnce(request);
            } catch (OptimisticLockingFailureException e) {
                attempt++;
                totalRetryCount.incrementAndGet();
                if (attempt >= MAX_RETRIES) {
                    throw e;
                }
                sleepWithJitter();
            }
        }
    }

    public long getRetryCount() {
        return totalRetryCount.get();
    }

    public void resetRetryCount() {
        totalRetryCount.set(0);
    }

    private void sleepWithJitter() {
        try {
            long delay = ThreadLocalRandom.current().nextLong(MIN_BACKOFF_MS, MAX_BACKOFF_MS + 1);
            Thread.sleep(delay);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("낙관적 락 재시도 대기 중 인터럽트가 발생했습니다.", ie);
        }
    }
}