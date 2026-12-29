package com.flashdeal.api.service.strategy;

import com.flashdeal.api.dto.OrderCreateRequest;
import com.flashdeal.api.dto.OrderResponse;
import lombok.RequiredArgsConstructor;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Service;

import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
public class V4RedissonLockOrderCreateStrategy implements OrderCreateStrategy {

    private static final String PRODUCT_LOCK_PREFIX = "lock:product:";
    private static final String USER_COUPON_LOCK_PREFIX = "lock:user-coupon:";
    private static final long WAIT_TIME_SEC = 10L;
    private static final long LEASE_TIME_SEC = 5L;

    private final RedissonClient redissonClient;
    private final V4RedissonLockOrderCreateWorker worker;

    @Override
    public String getStrategy() {
        return "v4";
    }

    @Override
    public OrderResponse createOrder(OrderCreateRequest request) {
        RLock productLock = redissonClient.getLock(PRODUCT_LOCK_PREFIX + request.productId());
        RLock couponLock = request.userCouponId() != null
                ? redissonClient.getLock(USER_COUPON_LOCK_PREFIX + request.userCouponId())
                : null;

        boolean productLocked = false;
        boolean couponLocked = false;
        try {
            // v2와 동일하게 락 획득 순서를 고정 (Product -> UserCoupon)해 분산 락 교착 방지
            productLocked = productLock.tryLock(WAIT_TIME_SEC, LEASE_TIME_SEC, TimeUnit.SECONDS);
            if (!productLocked) {
                throw new IllegalStateException("상품 주문 락 획득에 실패했습니다. 잠시 후 다시 시도해주세요.");
            }

            if (couponLock != null) {
                couponLocked = couponLock.tryLock(WAIT_TIME_SEC, LEASE_TIME_SEC, TimeUnit.SECONDS);
                if (!couponLocked) {
                    throw new IllegalStateException("쿠폰 사용 락 획득에 실패했습니다. 잠시 후 다시 시도해주세요.");
                }
            }

            return worker.createOrderInTransaction(request);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("주문 락 대기 중 인터럽트가 발생했습니다.", e);
        } finally {
            if (couponLocked && couponLock != null && couponLock.isHeldByCurrentThread()) {
                couponLock.unlock();
            }
            if (productLocked && productLock.isHeldByCurrentThread()) {
                productLock.unlock();
            }
        }
    }
}