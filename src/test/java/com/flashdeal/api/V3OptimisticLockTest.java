package com.flashdeal.api;

import com.flashdeal.api.domain.Coupon;
import com.flashdeal.api.domain.Product;
import com.flashdeal.api.dto.OrderCreateRequest;
import com.flashdeal.api.repository.CouponRepository;
import com.flashdeal.api.repository.OrderRepository;
import com.flashdeal.api.repository.ProductRepository;
import com.flashdeal.api.repository.UserCouponRepository;
import com.flashdeal.api.service.CouponService;
import com.flashdeal.api.service.OrderService;
import com.flashdeal.api.service.strategy.V3OptimisticLockCouponIssueStrategy;
import com.flashdeal.api.service.strategy.V3OptimisticLockOrderCreateStrategy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.test.context.TestPropertySource;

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
class V3OptimisticLockTest {

    @Autowired private CouponService couponService;
    @Autowired private OrderService orderService;
    @Autowired private V3OptimisticLockCouponIssueStrategy v3CouponStrategy;
    @Autowired private V3OptimisticLockOrderCreateStrategy v3OrderStrategy;
    @Autowired private CouponRepository couponRepository;
    @Autowired private UserCouponRepository userCouponRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private OrderRepository orderRepository;

    @BeforeEach
    void resetCounters() {
        v3CouponStrategy.resetRetryCount();
        v3OrderStrategy.resetRetryCount();
    }

    @AfterEach
    void tearDown() {
        orderRepository.deleteAllInBatch();
        userCouponRepository.deleteAllInBatch();
        productRepository.deleteAllInBatch();
        couponRepository.deleteAllInBatch();
    }

    @Test
    @DisplayName("[v3] 낙관적 락: 선착순 쿠폰 30매에 100명 동시 요청 시 정합성 유지 및 충돌·재시도 폭증 확인")
    void issueCouponWithOptimisticLock() throws InterruptedException {
        int totalQuantity = 30;
        int requestUsers = 100;
        int threadPoolSize = 32;
        Coupon coupon = couponRepository.save(new Coupon("선착순 5,000원 할인", totalQuantity, 5000));

        ExecutorService executor = Executors.newFixedThreadPool(threadPoolSize);
        CountDownLatch ready = new CountDownLatch(threadPoolSize);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(requestUsers);

        AtomicInteger success = new AtomicInteger();
        AtomicInteger businessFail = new AtomicInteger();
        AtomicInteger retryExhausted = new AtomicInteger();
        AtomicInteger deadlockOrLockFail = new AtomicInteger();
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
                        couponService.issueCoupon(coupon.getId(), userId, "v3");
                        success.incrementAndGet();
                    } catch (IllegalStateException e) {
                        businessFail.incrementAndGet();
                    } catch (OptimisticLockingFailureException e) {
                        retryExhausted.incrementAndGet();
                    } catch (CannotAcquireLockException e) {
                        deadlockOrLockFail.incrementAndGet();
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
                throw new IllegalStateException("30초 내에 v3 쿠폰 테스트가 완료되지 않았습니다.");
            }
            elapsedMs = (System.nanoTime() - startedAt) / 1_000_000;
        } finally {
            executor.shutdown();
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        }

        Coupon updated = couponRepository.findById(coupon.getId()).orElseThrow();
        long actualUserCoupons = userCouponRepository.countByCouponId(coupon.getId());

        System.out.println("================ [v3 쿠폰 낙관적 락 결과] ================");
        System.out.printf("목표 발급 수량      : %d매 (동시 요청 %d명, 소요 %d ms)%n", totalQuantity, requestUsers, elapsedMs);
        System.out.printf("요청 성공 / 소진거절 : %d건 / %d건%n", success.get(), businessFail.get());
        System.out.printf("재시도초과 / 데드락  : %d건 / %d건 (기타 %d건)%n",
                retryExhausted.get(), deadlockOrLockFail.get(), otherFail.get());
        System.out.printf("총 충돌·재시도 횟수  : %d회%n", v3CouponStrategy.getRetryCount());
        if (sampleOtherError.get() != null) {
            System.out.printf("기타 예외 샘플      : %s%n", sampleOtherError.get());
        }
        System.out.printf("coupons.issued_qty  : %d (version=%d)%n", updated.getIssuedQuantity(), updated.getVersion());
        System.out.printf("user_coupons 실제 행: %d%n", actualUserCoupons);
        System.out.println("=========================================================");

        assertThat(success.get()).isEqualTo(totalQuantity);
        assertThat(businessFail.get()).isEqualTo(requestUsers - totalQuantity);
        assertThat(retryExhausted.get()).isZero();
        assertThat(deadlockOrLockFail.get()).isZero();
        assertThat(otherFail.get()).isZero();
        assertThat(updated.getIssuedQuantity()).isEqualTo(totalQuantity);
        assertThat(actualUserCoupons).isEqualTo(totalQuantity);
        assertThat(v3CouponStrategy.getRetryCount()).isGreaterThan(0);
    }

    @Test
    @DisplayName("[v3] 낙관적 락: 상품 재고 30개에 100명 동시 주문 시 정합성 유지 및 충돌·재시도 폭증 확인")
    void createOrderWithOptimisticLock() throws InterruptedException {
        int initialStock = 30;
        int requestUsers = 100;
        int threadPoolSize = 32;
        Product product = productRepository.save(new Product("한정판 키보드", 100_000, initialStock));

        ExecutorService executor = Executors.newFixedThreadPool(threadPoolSize);
        CountDownLatch ready = new CountDownLatch(threadPoolSize);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(requestUsers);

        AtomicInteger success = new AtomicInteger();
        AtomicInteger businessFail = new AtomicInteger();
        AtomicInteger retryExhausted = new AtomicInteger();
        AtomicInteger deadlockOrLockFail = new AtomicInteger();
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
                        orderService.createOrder(new OrderCreateRequest(userId, product.getId(), null, 1), "v3");
                        success.incrementAndGet();
                    } catch (IllegalStateException e) {
                        businessFail.incrementAndGet();
                    } catch (OptimisticLockingFailureException e) {
                        retryExhausted.incrementAndGet();
                    } catch (CannotAcquireLockException e) {
                        deadlockOrLockFail.incrementAndGet();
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
                throw new IllegalStateException("30초 내에 v3 주문 테스트가 완료되지 않았습니다.");
            }
            elapsedMs = (System.nanoTime() - startedAt) / 1_000_000;
        } finally {
            executor.shutdown();
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        }

        Product updated = productRepository.findById(product.getId()).orElseThrow();
        long actualOrders = orderRepository.countByProductId(product.getId());

        System.out.println("================ [v3 상품 낙관적 락 결과] ================");
        System.out.printf("초기 재고 수량      : %d개 (동시 요청 %d명, 소요 %d ms)%n", initialStock, requestUsers, elapsedMs);
        System.out.printf("요청 성공 / 재고부족 : %d건 / %d건%n", success.get(), businessFail.get());
        System.out.printf("재시도초과 / 데드락  : %d건 / %d건 (기타 %d건)%n",
                retryExhausted.get(), deadlockOrLockFail.get(), otherFail.get());
        System.out.printf("총 충돌·재시도 횟수  : %d회%n", v3OrderStrategy.getRetryCount());
        if (sampleOtherError.get() != null) {
            System.out.printf("기타 예외 샘플      : %s%n", sampleOtherError.get());
        }
        System.out.printf("products 남은 재고  : %d (version=%d)%n", updated.getStockQuantity(), updated.getVersion());
        System.out.printf("orders 실제 주문 행 : %d%n", actualOrders);
        System.out.println("=========================================================");

        assertThat(success.get()).isEqualTo(initialStock);
        assertThat(businessFail.get()).isEqualTo(requestUsers - initialStock);
        assertThat(retryExhausted.get()).isZero();
        assertThat(deadlockOrLockFail.get()).isZero();
        assertThat(otherFail.get()).isZero();
        assertThat(updated.getStockQuantity()).isZero();
        assertThat(actualOrders).isEqualTo(initialStock);
        assertThat(v3OrderStrategy.getRetryCount()).isGreaterThan(0);
    }

    @Test
    @DisplayName("[v3] 낙관적 락: 동일 유저 10회 동시 쿠폰 발급 시 재시도 후 중복 차단 확인")
    void preventDuplicateUserWithOptimisticLock() throws InterruptedException {
        Coupon coupon = couponRepository.save(new Coupon("1인 1매 테스트 쿠폰", 100, 3000));
        int concurrentRequests = 10;

        ExecutorService executor = Executors.newFixedThreadPool(concurrentRequests);
        CountDownLatch ready = new CountDownLatch(concurrentRequests);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(concurrentRequests);

        AtomicInteger success = new AtomicInteger();
        AtomicInteger duplicateBlockedByApp = new AtomicInteger();
        AtomicInteger duplicateBlockedByDb = new AtomicInteger();
        AtomicInteger otherFail = new AtomicInteger();
        AtomicReference<String> sampleOtherError = new AtomicReference<>();

        try {
            for (int i = 0; i < concurrentRequests; i++) {
                executor.submit(() -> {
                    try {
                        ready.countDown();
                        start.await();
                        couponService.issueCoupon(coupon.getId(), 1L, "v3");
                        success.incrementAndGet();
                    } catch (IllegalStateException e) {
                        duplicateBlockedByApp.incrementAndGet();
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
                throw new IllegalStateException("30초 내에 v3 중복 발급 테스트가 완료되지 않았습니다.");
            }
        } finally {
            executor.shutdown();
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        }

        Coupon updated = couponRepository.findById(coupon.getId()).orElseThrow();
        long actualUserCoupons = userCouponRepository.countByCouponId(coupon.getId());

        System.out.println("============= [v3 동일 유저 중복 발급 방어] =============");
        System.out.printf("성공: %d / 앱 체크 차단: %d / DB UNIQUE 차단: %d / 기타: %d%n",
                success.get(), duplicateBlockedByApp.get(), duplicateBlockedByDb.get(), otherFail.get());
        System.out.printf("총 충돌·재시도 횟수: %d회%n", v3CouponStrategy.getRetryCount());
        if (sampleOtherError.get() != null) {
            System.out.printf("기타 예외 샘플: %s%n", sampleOtherError.get());
        }
        System.out.printf("coupons.issued_qty: %d / user_coupons 최종 행: %d%n",
                updated.getIssuedQuantity(), actualUserCoupons);
        System.out.println("=========================================================");

        assertThat(success.get()).isEqualTo(1);
        assertThat(duplicateBlockedByApp.get() + duplicateBlockedByDb.get()).isEqualTo(concurrentRequests - 1);
        assertThat(otherFail.get()).isZero();
        assertThat(updated.getIssuedQuantity()).isEqualTo(1);
        assertThat(actualUserCoupons).isEqualTo(1);
    }
}