package com.flashdeal.api.service.strategy;

import com.flashdeal.api.dto.CouponIssueResponse;
import lombok.RequiredArgsConstructor;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Service;

import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
public class V4RedissonLockCouponIssueStrategy implements CouponIssueStrategy {

    private static final String LOCK_PREFIX = "lock:coupon:";
    private static final long WAIT_TIME_SEC = 10L;
    private static final long LEASE_TIME_SEC = 5L;

    private final RedissonClient redissonClient;
    private final V4RedissonLockCouponIssueWorker worker;

    @Override
    public String getStrategy() {
        return "v4";
    }

    @Override
    public CouponIssueResponse issue(Long couponId, Long userId) {
        RLock lock = redissonClient.getLock(LOCK_PREFIX + couponId);
        boolean acquired = false;
        try {
            acquired = lock.tryLock(WAIT_TIME_SEC, LEASE_TIME_SEC, TimeUnit.SECONDS);
            if (!acquired) {
                throw new IllegalStateException("쿠폰 발급 락 획득에 실패했습니다. 잠시 후 다시 시도해주세요.");
            }
            return worker.issueInTransaction(couponId, userId);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("쿠폰 발급 락 대기 중 인터럽트가 발생했습니다.", e);
        } finally {
            if (acquired && lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }
}