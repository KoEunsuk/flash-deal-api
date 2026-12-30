package com.flashdeal.api;

import com.flashdeal.api.domain.Coupon;
import com.flashdeal.api.dto.CouponCreateRequest;
import com.flashdeal.api.dto.CouponResponse;
import com.flashdeal.api.repository.CouponRepository;
import com.flashdeal.api.repository.OrderRepository;
import com.flashdeal.api.repository.ProductRepository;
import com.flashdeal.api.repository.UserCouponRepository;
import com.flashdeal.api.service.CouponService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.TestPropertySource;

import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@TestPropertySource(properties = {
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF"
})
class V5RedisLuaCouponTest {

    @Autowired private CouponService couponService;
    @Autowired private CouponRepository couponRepository;
    @Autowired private UserCouponRepository userCouponRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private OrderRepository orderRepository;
    @Autowired private StringRedisTemplate stringRedisTemplate;

    @AfterEach
    void tearDown() {
        orderRepository.deleteAllInBatch();
        userCouponRepository.deleteAllInBatch();
        productRepository.deleteAllInBatch();
        couponRepository.deleteAllInBatch();

        Set<String> keys = stringRedisTemplate.keys("coupon:*");
        if (keys != null && !keys.isEmpty()) {
            stringRedisTemplate.delete(keys);
        }
    }

    @Test
    @DisplayName("[v5] Redis Lua Script: 선착순 쿠폰 30매에 100명 동시 요청 시 정확히 30매 발급·탈락자 DB 진입 차단")
    void issueCouponWithRedisLuaScript() throws InterruptedException {
        int totalQuantity = 30;
        int requestUsers = 100;
        int threadPoolSize = 32;
        CouponResponse created = couponService.createCoupon(
                new CouponCreateRequest("선착순 5,000원 할인", totalQuantity, 5000)
        );
        Long couponId = created.id();

        ExecutorService executor = Executors.newFixedThreadPool(threadPoolSize);
        CountDownLatch ready = new CountDownLatch(threadPoolSize);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(requestUsers);

        AtomicInteger success = new AtomicInteger();
        AtomicInteger businessFail = new AtomicInteger();
        AtomicInteger otherFail = new AtomicInteger();
        AtomicReference<String> sampleOtherError = new AtomicReference<>();

        long elapsedMs;
        try {
            long startedAt = System.nanoTime();
            for (int i = 1; i <= requestUsers; i++) {
                long userId = i;
                executor.submit(() -> {
                    try {
                        ready.countDown();
                        start.await();
                        couponService.issueCoupon(couponId, userId, "v5");
                        success.incrementAndGet();
                    } catch (IllegalStateException e) {
                        businessFail.incrementAndGet();
                    } catch (Exception e) {
                        otherFail.incrementAndGet();
                        sampleOtherError.compareAndSet(null, e.getClass().getSimpleName() + ": " + e.getMessage());
                    } finally {
                        done.countDown();
                    }
                });
            }

            ready.await();
            start.countDown();
            if (!done.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("30초 내에 v5 쿠폰 테스트가 완료되지 않았습니다.");
            }
            elapsedMs = (System.nanoTime() - startedAt) / 1_000_000;
        } finally {
            executor.shutdown();
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        }

        Coupon updated = couponRepository.findById(couponId).orElseThrow();
        long actualUserCoupons = userCouponRepository.countByCouponId(couponId);
        Long redisIssuedCount = stringRedisTemplate.opsForSet().size("coupon:" + couponId + ":users");

        System.out.println("============= [v5 쿠폰 Redis Lua Script 결과] =============");
        System.out.printf("목표 발급 수량      : %d매 (동시 요청 %d명, 소요 %d ms)%n", totalQuantity, requestUsers, elapsedMs);
        System.out.printf("요청 성공 / 소진거절 : %d건 / %d건 (기타 예외 %d건)%n",
                success.get(), businessFail.get(), otherFail.get());
        if (sampleOtherError.get() != null) {
            System.out.printf("기타 예외 샘플      : %s%n", sampleOtherError.get());
        }
        System.out.printf("coupons.issued_qty  : %d (version=%d)%n", updated.getIssuedQuantity(), updated.getVersion());
        System.out.printf("user_coupons / Redis: %d행 / %d건%n", actualUserCoupons, redisIssuedCount);
        System.out.println("===========================================================");

        assertThat(success.get()).isEqualTo(totalQuantity);
        assertThat(businessFail.get()).isEqualTo(requestUsers - totalQuantity);
        assertThat(otherFail.get()).isZero();
        assertThat(updated.getIssuedQuantity()).isEqualTo(totalQuantity);
        assertThat(actualUserCoupons).isEqualTo(totalQuantity);
        assertThat(redisIssuedCount).isEqualTo(totalQuantity);
    }

    @Test
    @DisplayName("[v5] Redis Lua Script: 동일 유저 10회 동시 쿠폰 발급 시 Redis SISMEMBER로 즉시 차단")
    void preventDuplicateUserWithRedisLuaScript() throws InterruptedException {
        CouponResponse created = couponService.createCoupon(
                new CouponCreateRequest("1인 1매 테스트 쿠폰", 100, 3000)
        );
        Long couponId = created.id();
        int concurrentRequests = 10;

        ExecutorService executor = Executors.newFixedThreadPool(concurrentRequests);
        CountDownLatch ready = new CountDownLatch(concurrentRequests);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(concurrentRequests);

        AtomicInteger success = new AtomicInteger();
        AtomicInteger duplicateBlockedByRedis = new AtomicInteger();
        AtomicInteger duplicateBlockedByDb = new AtomicInteger();
        AtomicInteger otherFail = new AtomicInteger();
        AtomicReference<String> sampleOtherError = new AtomicReference<>();

        try {
            for (int i = 0; i < concurrentRequests; i++) {
                executor.submit(() -> {
                    try {
                        ready.countDown();
                        start.await();
                        couponService.issueCoupon(couponId, 1L, "v5");
                        success.incrementAndGet();
                    } catch (IllegalStateException e) {
                        duplicateBlockedByRedis.incrementAndGet();
                    } catch (DataIntegrityViolationException e) {
                        duplicateBlockedByDb.incrementAndGet();
                    } catch (Exception e) {
                        otherFail.incrementAndGet();
                        sampleOtherError.compareAndSet(null, e.getClass().getSimpleName() + ": " + e.getMessage());
                    } finally {
                        done.countDown();
                    }
                });
            }

            ready.await();
            start.countDown();
            if (!done.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("30초 내에 v5 중복 발급 테스트가 완료되지 않았습니다.");
            }
        } finally {
            executor.shutdown();
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        }

        Coupon updated = couponRepository.findById(couponId).orElseThrow();
        long actualUserCoupons = userCouponRepository.countByCouponId(couponId);

        System.out.println("=========== [v5 동일 유저 중복 발급 방어] ===========");
        System.out.printf("성공: %d / Redis Lua 차단: %d / DB UNIQUE 차단: %d / 기타: %d%n",
                success.get(), duplicateBlockedByRedis.get(), duplicateBlockedByDb.get(), otherFail.get());
        if (sampleOtherError.get() != null) {
            System.out.printf("기타 예외 샘플: %s%n", sampleOtherError.get());
        }
        System.out.printf("coupons.issued_qty: %d / user_coupons 최종 행: %d%n",
                updated.getIssuedQuantity(), actualUserCoupons);
        System.out.println("=====================================================");

        assertThat(success.get()).isEqualTo(1);
        assertThat(duplicateBlockedByRedis.get()).isEqualTo(concurrentRequests - 1);
        assertThat(duplicateBlockedByDb.get()).isZero();
        assertThat(otherFail.get()).isZero();
        assertThat(updated.getIssuedQuantity()).isEqualTo(1);
        assertThat(actualUserCoupons).isEqualTo(1);
    }

    @Test
    @DisplayName("[v5] Redis 총량 캐시 미초기화(-3) 시 DB 폴백 자동 적재 후 정상 발급")
    void fallbackWhenRedisTotalKeyIsMissing() {
        // CouponService가 아닌 Repository로 직접 저장해 Redis 캐시가 비어 있는 상태 재현
        Coupon coupon = couponRepository.save(new Coupon("캐시 폴백 테스트 쿠폰", 5, 1000));

        couponService.issueCoupon(coupon.getId(), 99L, "v5");

        Coupon updated = couponRepository.findById(coupon.getId()).orElseThrow();
        String cachedTotal = stringRedisTemplate.opsForValue().get("coupon:" + coupon.getId() + ":total");
        assertThat(updated.getIssuedQuantity()).isEqualTo(1);
        assertThat(cachedTotal).isEqualTo("5");
    }
}